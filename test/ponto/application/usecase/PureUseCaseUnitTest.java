package ponto.application.usecase;

import org.junit.jupiter.api.Test;
import ponto.application.port.in.timesheet.RegisterEntryUseCase;
import ponto.application.port.out.ReadCachePort;
import ponto.application.port.out.TimesheetRepository;
import ponto.application.port.out.TransactionPort;
import ponto.application.port.out.VaultRepository;
import ponto.application.usecase.timesheet.RegisterEntryInteractor;
import ponto.application.usecase.vault.CreateVaultItemInteractor;
import ponto.application.usecase.vault.RekeyVaultInteractor;
import ponto.domain.exception.Bad;
import ponto.domain.exception.NeedConfirm;
import ponto.domain.exception.VaultSealed;
import ponto.domain.model.common.CacheDomain;
import ponto.domain.model.timesheet.DayFlags;
import ponto.domain.model.timesheet.Entry;
import ponto.domain.model.timesheet.TimesheetStats;
import ponto.domain.model.vault.VaultDraft;
import ponto.domain.model.vault.VaultItem;
import ponto.domain.model.vault.VaultMeta;
import ponto.domain.model.vault.VaultRewrap;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Pure in-memory unit tests for CQRS interactors — zero PostgreSQL, zero Javalin, zero I/O.
 * Demonstrates the testability enabled by Hexagonal Ports & Adapters.
 */
class PureUseCaseUnitTest {

    private static final TransactionPort NOOP_TX = new TransactionPort() {
        @Override public <T> T execute(Supplier<T> work) { return work.get(); }
        @Override public void executeVoid(Runnable work) { work.run(); }
    };

    private static final class RecordingCache implements ReadCachePort {
        final List<CacheDomain> invalidated = new ArrayList<>();
        @Override public <T> T get(int companyId, CacheDomain domain, String key, Supplier<T> loader) { return loader.get(); }
        @Override public void invalidate(int companyId, CacheDomain... domains) { invalidated.addAll(Arrays.asList(domains)); }
        @Override public void invalidateDomain(CacheDomain... domains) { invalidated.addAll(Arrays.asList(domains)); }
        @Override public void invalidateAll() { }
    }

    @Test
    void registerEntryRejectsEmptyAndOverlapAndInvalidatesCache() {
        Map<Integer, Entry> store = new LinkedHashMap<>();
        AtomicInteger seq = new AtomicInteger(0);
        TimesheetRepository fakeRepo = new InMemoryTimesheetRepo(store, seq);
        RecordingCache cache = new RecordingCache();

        RegisterEntryInteractor uc = new RegisterEntryInteractor(NOOP_TX, fakeRepo, cache, () -> 1);

        LocalDate day = LocalDate.of(2026, 6, 15);
        assertThrows(Bad.class, () -> uc.execute(new RegisterEntryUseCase.Command(day, null, null, "", false, false, false)));

        Entry first = uc.execute(new RegisterEntryUseCase.Command(day, LocalTime.of(9, 0), LocalTime.of(12, 0), "manhã", false, false, false));
        assertEquals(1, first.id());
        assertTrue(cache.invalidated.contains(CacheDomain.TIMESHEET));
        assertTrue(cache.invalidated.contains(CacheDomain.DIARIO));

        NeedConfirm nc = assertThrows(NeedConfirm.class, () ->
                uc.execute(new RegisterEntryUseCase.Command(day, LocalTime.of(11, 0), LocalTime.of(14, 0), "sobreposto", false, false, false)));
        assertEquals("overlap", nc.code);

        Entry confirmed = uc.execute(new RegisterEntryUseCase.Command(day, LocalTime.of(11, 0), LocalTime.of(14, 0), "sobreposto", false, false, true));
        assertEquals(2, confirmed.id());
    }

    @Test
    void vaultInteractorsEnforceSealBeforeWriteAndRekey() {
        VaultRepository unsealedRepo = new StubVaultRepo(false);
        CreateVaultItemInteractor create = new CreateVaultItemInteractor(unsealedRepo);
        RekeyVaultInteractor rekey = new RekeyVaultInteractor(unsealedRepo);

        assertThrows(VaultSealed.class, () -> create.execute(1, "opaque-blob"));
        assertThrows(VaultSealed.class, () -> rekey.execute("pbkdf2", "salt", 600000, "check", List.of()));
    }

    private static final class InMemoryTimesheetRepo implements TimesheetRepository {
        private final Map<Integer, Entry> map;
        private final AtomicInteger seq;
        InMemoryTimesheetRepo(Map<Integer, Entry> map, AtomicInteger seq) { this.map = map; this.seq = seq; }
        @Override public List<Entry> on(LocalDate d) { return map.values().stream().filter(e -> e.dia().equals(d)).toList(); }
        @Override public Entry byId(int id) { return map.get(id); }
        @Override public int insert(LocalDate dia, LocalTime tin, LocalTime tout, String just) {
            int id = seq.incrementAndGet();
            map.put(id, new Entry(id, dia, tin, tout, just, "2026-06-15 09:00"));
            return id;
        }
        @Override public void update(Entry e) { map.put(e.id(), e); }
        @Override public List<Entry> recent(int n, int skip) { return List.of(); }
        @Override public List<Entry> between(LocalDate a, LocalDate b) { return List.of(); }
        @Override public List<Entry> between(LocalDate a, LocalDate b, int n, int skip) { return List.of(); }
        @Override public int countBetween(LocalDate a, LocalDate b) { return 0; }
        @Override public List<Entry> all() { return List.copyOf(map.values()); }
        @Override public List<Entry> byDay(String like, int n, int skip) { return List.of(); }
        @Override public List<Entry> byDay(String like) { return List.of(); }
        @Override public int countDay(String like) { return 0; }
        @Override public List<Entry> search(String q) { return List.of(); }
        @Override public List<Entry> openAll() { return List.of(); }
        @Override public int count() { return map.size(); }
        @Override public TimesheetStats stats() { return new TimesheetStats(map.size(), null, null); }
        @Override public LocalDate min() { return null; }
        @Override public LocalDate max() { return null; }
        @Override public void clearTimes(Entry e) { }
        @Override public void delete(int id) { map.remove(id); }
        @Override public int deleteDay(LocalDate d) { return 0; }
        @Override public int countOn(LocalDate d) { return on(d).size(); }
        @Override public boolean flagOn(LocalDate d, String flag) { return false; }
        @Override public void flagSet(LocalDate d, String flag) { }
        @Override public void flagClear(LocalDate d, String flag) { }
        @Override public List<LocalDate> flags(String flag, String like) { return List.of(); }
        @Override public DayFlags allFlags() { return new DayFlags(List.of(), List.of()); }
    }

    private static final class StubVaultRepo implements VaultRepository {
        private final boolean sealed;
        StubVaultRepo(boolean sealed) { this.sealed = sealed; }
        @Override public VaultMeta meta() { return sealed ? new VaultMeta("pbkdf2", "salt", 600000, "check", "", 1, true) : new VaultMeta("", "", 0, "", "", 0, false); }
        @Override public VaultMeta create(String kdf, String salt, int iterations, String check) { return meta(); }
        @Override public List<VaultItem> list(Integer companyFilter) { return List.of(); }
        @Override public VaultItem byId(int id) { return null; }
        @Override public VaultItem create(int companyId, String blob) { return null; }
        @Override public VaultItem update(int id, String blob, int revision) { return null; }
        @Override public void delete(int id) { }
        @Override public VaultMeta rekey(String kdf, String salt, int iterations, String check, List<VaultRewrap> items) { return meta(); }
        @Override public List<VaultItem> createAll(List<VaultDraft> drafts) { return List.of(); }
        @Override public int count() { return 0; }
        @Override public int countCompany(int companyId) { return 0; }
        @Override public List<Integer> idsOf(int companyId) { return List.of(); }
    }
}
