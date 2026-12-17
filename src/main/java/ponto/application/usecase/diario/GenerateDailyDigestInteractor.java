package ponto.application.usecase.diario;

import ponto.application.port.in.diario.GenerateDailyDigestUseCase;
import ponto.application.port.out.AiAssistPort;
import ponto.application.port.out.DiarioRepository;
import ponto.application.port.out.ReadCachePort;
import ponto.domain.model.common.CacheDomain;
import ponto.domain.model.diario.DayDigest;
import ponto.domain.model.diario.DaySummary;
import ponto.domain.model.diario.DigestView;
import ponto.domain.model.timesheet.Entry;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.function.IntSupplier;
import java.util.function.Predicate;

/**
 * Generates a daily digest in three non-blocking phases:
 * 1. Capture (short read transaction),
 * 2. Summarize (AI call outside any transaction/lock),
 * 3. Persist (upsert with facts hash + cache invalidation).
 */
public final class GenerateDailyDigestInteractor implements GenerateDailyDigestUseCase {
    private final DiarioRepository repo;
    private final AiAssistPort defaultAssist;
    private final ReadCachePort cache;
    private final IntSupplier companyId;
    private final IntSupplier dailyMins;
    private final Predicate<LocalDate> falta;
    private final Predicate<LocalDate> normal;

    public GenerateDailyDigestInteractor(DiarioRepository repo, AiAssistPort defaultAssist,
                                         ReadCachePort cache, IntSupplier companyId,
                                         IntSupplier dailyMins, Predicate<LocalDate> falta,
                                         Predicate<LocalDate> normal) {
        this.repo = repo;
        this.defaultAssist = defaultAssist;
        this.cache = cache;
        this.companyId = companyId;
        this.dailyMins = dailyMins;
        this.falta = falta;
        this.normal = normal;
    }

    @Override
    public DigestView execute(LocalDate dia) {
        return execute(dia, null);
    }

    @Override
    public DigestView execute(LocalDate dia, AiAssistPort overrideAssist) {
        Map<String, Object> snap = repo.snapshot(dia, dailyMins.getAsInt(), falta.test(dia), normal.test(dia));
        List<Entry> entries = repo.entriesOf(dia);
        String facts = repo.factsText(snap, entries);
        String factsHash = repo.hashFacts(facts);

        AiAssistPort helper = overrideAssist != null ? overrideAssist : defaultAssist;
        DaySummary s = helper.summarizeDay(facts);
        StringBuilder body = new StringBuilder(s.summary() == null ? "" : s.summary().trim());
        if (s.bullets() != null) {
            for (String b : s.bullets()) {
                if (b == null || b.isBlank()) continue;
                body.append("\n- ").append(b.trim());
            }
        }
        String model = s.fromModel() ? helper.model() : "fallback";

        DayDigest dig = repo.upsert(dia, body.toString().trim(), facts, model, factsHash);
        cache.invalidate(companyId.getAsInt(), CacheDomain.DIARIO);
        return new DigestView(dig.diaIso(), dig.summary(), dig.facts(), dig.model(), dig.crea(), dig.upd());
    }
}
