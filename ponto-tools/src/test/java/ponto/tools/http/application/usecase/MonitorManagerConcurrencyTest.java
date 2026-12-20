package ponto.tools.http.application.usecase;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import ponto.tools.http.application.port.in.ManageKeychainSecretUseCase;
import ponto.tools.http.application.port.in.SendHttpRequestUseCase;
import ponto.tools.http.application.port.out.CollectionStorePort;
import ponto.tools.http.application.port.out.HttpClientPort;
import ponto.tools.http.application.port.out.JsonPort;
import ponto.tools.http.application.port.out.MonitorStorePort;
import ponto.tools.http.adapter.out.storage.MonitorStore;
import ponto.tools.http.domain.HttpModels;
import ponto.tools.http.domain.monitor.MonitorDomain;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Deterministic race-condition reproductions for the scenario: interval 5s,
 * timeout 30s, a 25s execution while the user edits, runs manually, pauses,
 * resumes and deletes the monitor, with many other monitors active.
 * Synchronization uses latches only — no arbitrary sleeps.
 */
class MonitorManagerConcurrencyTest {

    @TempDir Path dir;

    static final class FakeSecrets implements ManageKeychainSecretUseCase {
        @Override public boolean available() { return false; }
        @Override public void put(String k, String v) { }
        @Override public void delete(String k) { }
        @Override public String resolveSecrets(String text, List<String> keys) { return text; }
    }

    static final class JacksonJson implements JsonPort {
        private final tools.jackson.databind.json.JsonMapper m = new tools.jackson.databind.json.JsonMapper();
        @Override public Object parse(String text) {
            try { return m.readValue(text, Object.class); } catch (Exception e) { return null; }
        }
    }

    static final class FakeCollection implements CollectionStorePort {
        final Map<String, Object> data = new LinkedHashMap<>();
        FakeCollection() {
            List<Map<String, Object>> items = new ArrayList<>();
            items.add(new LinkedHashMap<>(Map.of("id", "r1", "name", "health", "method", "GET",
                    "url", "http://fake/health",
                    "headers", List.of(Map.of("name", "Authorization", "value", "Bearer topsecret123", "enabled", true)),
                    "body", "", "bodyMode", "none", "timeoutSeconds", 30)));
            items.add(new LinkedHashMap<>(Map.of("id", "r2", "name", "other", "method", "GET",
                    "url", "http://fake/other", "headers", List.of(), "body", "", "bodyMode", "none",
                    "timeoutSeconds", 30)));
            data.put("name", "c"); data.put("items", items);
            data.put("environments", List.of()); data.put("activeEnvironmentId", null);
            data.put("collectionVariables", Map.of());
        }
        @Override public Path path() { return Path.of("collection.json"); }
        @Override public long revision() { return 1; }
        @Override public Map<String, Object> load() { return data; }
        @Override public Map<String, Object> save(Map<String, Object> d) { return d; }
    }

    static final class FakeHttp implements HttpClientPort {
        volatile java.util.function.Function<HttpModels.HttpRequest, HttpModels.HttpResponse> handler;
        final AtomicInteger sends = new AtomicInteger();
        @Override public HttpModels.HttpResponse send(HttpModels.HttpRequest req) {
            sends.incrementAndGet();
            if (handler != null) return handler.apply(req);
            return ok(200, 10);
        }
        static HttpModels.HttpResponse ok(int status, long ms) {
            return new HttpModels.HttpResponse(status, "OK", List.of(), "{}", false, "application/json", ms, null);
        }
    }

    /** Delegating store with latch gates that freeze a write mid-flight, deterministically. */
    static final class GatedStore implements MonitorStorePort {
        final MonitorStore delegate;
        volatile CountDownLatch recordRunEntered, recordRunRelease;
        volatile CountDownLatch saveEntered, saveRelease;
        GatedStore(Path file) { this.delegate = new MonitorStore(file); }
        @Override public Path path() { return delegate.path(); }
        @Override public MonitorDomain.MonitorSettings settings() throws IOException { return delegate.settings(); }
        @Override public void saveSettings(MonitorDomain.MonitorSettings s) throws IOException { delegate.saveSettings(s); }
        @Override public List<MonitorDomain.MonitorConfig> list() throws IOException { return delegate.list(); }
        @Override public MonitorDomain.MonitorConfig find(String id) throws IOException { return delegate.find(id); }
        @Override public MonitorDomain.MonitorConfig save(MonitorDomain.MonitorConfig c) throws IOException {
            gate(saveEntered, saveRelease); return delegate.save(c);
        }
        @Override public void delete(String id) throws IOException { delegate.delete(id); }
        @Override public MonitorDomain.MonitorState state(String id) throws IOException { return delegate.state(id); }
        @Override public Map<String, MonitorDomain.MonitorState> states() throws IOException { return delegate.states(); }
        @Override public void recordRun(String id, MonitorDomain.MonitorState s, MonitorDomain.MonitorRun r,
                                        MonitorDomain.MonitorSettings settings) throws IOException {
            gate(recordRunEntered, recordRunRelease); delegate.recordRun(id, s, r, settings);
        }
        @Override public void updateState(String id, MonitorDomain.MonitorState s) throws IOException { delegate.updateState(id, s); }
        @Override public List<MonitorDomain.MonitorRun> history(String id, int limit) throws IOException { return delegate.history(id, limit); }
        @Override public void prune(Instant now, MonitorDomain.MonitorSettings s) throws IOException { delegate.prune(now, s); }
        private static void gate(CountDownLatch entered, CountDownLatch release) throws IOException {
            if (entered == null) return;
            entered.countDown();
            try { if (!release.await(10, TimeUnit.SECONDS)) throw new IOException("gate timeout"); }
            catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new IOException("interrupted", e); }
        }
    }

    MonitorStore realStore;
    GatedStore store;
    FakeHttp http;
    FakeCollection collection;
    MonitorManager manager;

    private static MonitorDomain.MonitorConfig cfg(String id, String requestId, int intervalSeconds) {
        return new MonitorDomain.MonitorConfig(id, "Mon " + id, requestId, intervalSeconds, 30,
                Set.of(200), 5000, 3, null, null, null, true);
    }

    private MonitorManager newManager(MonitorStorePort s) {
        SendHttpRequestUseCase send = new SendHttpRequestInteractor(http, null, new FakeSecrets(), null, 1_000_000L, new JacksonJson());
        MonitorManager m = new MonitorManager(s, collection, send, new JacksonJson());
        m.start();
        return m;
    }

    @BeforeEach void setUp() throws IOException {
        realStore = new MonitorStore(dir.resolve("monitors.json"));
        store = new GatedStore(dir.resolve("monitors.json"));
        http = new FakeHttp();
        collection = new FakeCollection();
        manager = newManager(store);
    }

    @AfterEach void tearDown() { manager.stop(); }


    /**
     * Starts a run that is blocked in the HTTP handler. A scheduled tick may
     * legitimately submit first (create sets nextRunAt=now); either way the
     * blocked execution must enter the handler exactly once.
     */
    private void startBlockedRun(String id, CountDownLatch entered) throws Exception {
        boolean accepted = manager.runNow(id);
        assertTrue(accepted || manager.isRunning(id), "run should be accepted or already scheduled by the tick");
        assertTrue(entered.await(10, TimeUnit.SECONDS), "execution should reach the HTTP handler");
    }

    /** Blocks the in-flight HTTP send until {@code release} opens; signals {@code entered} once inside. */
    private void blockSend(CountDownLatch entered, CountDownLatch release) {
        http.handler = req -> {
            entered.countDown();
            try { release.await(10, TimeUnit.SECONDS); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            return FakeHttp.ok(200, 10);
        };
    }

    @Test void staleRecordRunAfterPauseIsDiscarded() throws Exception {
        manager.create(cfg("m1", "r1", 5));
        CountDownLatch entered = new CountDownLatch(1), release = new CountDownLatch(1);
        blockSend(entered, release);
        store.recordRunEntered = new CountDownLatch(1);
        store.recordRunRelease = new CountDownLatch(1);
        startBlockedRun("m1", entered);
        release.countDown();
        // The completion reached the recordRun gate (generation check already passed).
        assertTrue(store.recordRunEntered.await(10, TimeUnit.SECONDS));
        manager.pause("m1");
        store.recordRunRelease.countDown();
        assertTrue(manager.awaitIdle(10, TimeUnit.SECONDS));
        assertEquals(MonitorDomain.Health.PAUSED, manager.state("m1").health(),
                "stale completion must not overwrite PAUSED");
        assertTrue(manager.history("m1", 10).isEmpty(), "stale completion must not write history");
    }

    @Test void staleRecordRunAfterUpdateDoesNotOverwriteNewState() throws Exception {
        // Long tick: the update's nextRunAt=now must not trigger a legitimate
        // second execution before the stale-completion assertions.
        manager.stop();
        store.saveSettings(new MonitorDomain.MonitorSettings(7, 4, 30));
        manager = newManager(store);
        manager.create(cfg("m1", "r1", 5));
        CountDownLatch entered = new CountDownLatch(1), release = new CountDownLatch(1);
        blockSend(entered, release);
        store.recordRunEntered = new CountDownLatch(1);
        store.recordRunRelease = new CountDownLatch(1);
        startBlockedRun("m1", entered);
        release.countDown();
        assertTrue(store.recordRunEntered.await(10, TimeUnit.SECONDS));
        manager.update("m1", cfg("m1", "r1", 30)); // new schedule: nextRunAt = now, interval 30
        Instant nextAfterUpdate = manager.state("m1").nextRunAt();
        store.recordRunRelease.countDown();
        assertTrue(manager.awaitIdle(10, TimeUnit.SECONDS));
        assertEquals(nextAfterUpdate, manager.state("m1").nextRunAt(),
                "stale completion must not overwrite the schedule set by update");
        assertTrue(manager.history("m1", 10).isEmpty());
    }

    @Test void staleRecordRunAfterDeleteIsDiscarded() throws Exception {
        manager.create(cfg("m1", "r1", 5));
        CountDownLatch entered = new CountDownLatch(1), release = new CountDownLatch(1);
        blockSend(entered, release);
        store.recordRunEntered = new CountDownLatch(1);
        store.recordRunRelease = new CountDownLatch(1);
        startBlockedRun("m1", entered);
        release.countDown();
        assertTrue(store.recordRunEntered.await(10, TimeUnit.SECONDS));
        manager.delete("m1");
        store.recordRunRelease.countDown();
        assertTrue(manager.awaitIdle(10, TimeUnit.SECONDS));
        assertNull(store.find("m1"), "deleted monitor must not be resurrected by a stale completion");
    }

    @Test void pauseAfterDeleteDoesNotResurrect() throws Exception {
        manager.create(cfg("m1", "r1", 5));
        store.saveEntered = new CountDownLatch(1);
        store.saveRelease = new CountDownLatch(1);
        Thread pauser = new Thread(() -> {
            try { manager.pause("m1"); } catch (IOException ignored) { }
        });
        pauser.start();
        assertTrue(store.saveEntered.await(10, TimeUnit.SECONDS), "pause reached its save");
        manager.delete("m1");
        store.saveRelease.countDown();
        pauser.join(10_000);
        assertFalse(pauser.isAlive());
        assertNull(store.find("m1"), "pause racing a delete must not resurrect the monitor");
    }

    @Test void updateAfterDeleteDoesNotResurrect() throws Exception {
        manager.create(cfg("m1", "r1", 5));
        store.saveEntered = new CountDownLatch(1);
        store.saveRelease = new CountDownLatch(1);
        Thread updater = new Thread(() -> {
            try { manager.update("m1", cfg("m1", "r2", 30)); } catch (IOException | RuntimeException ignored) { }
        });
        updater.start();
        assertTrue(store.saveEntered.await(10, TimeUnit.SECONDS), "update reached its save");
        manager.delete("m1");
        store.saveRelease.countDown();
        updater.join(10_000);
        assertFalse(updater.isAlive());
        assertNull(store.find("m1"), "update racing a delete must not resurrect the monitor");
    }

    @Test void settingsChangeWhileRequestInFlightDoesNotLeakPermits() throws Exception {
        store.saveSettings(new MonitorDomain.MonitorSettings(7, 1, 1));
        manager.create(cfg("m1", "r1", 60));
        manager.create(cfg("m2", "r2", 60));
        CountDownLatch entered1 = new CountDownLatch(1), release1 = new CountDownLatch(1);
        http.handler = req -> {
            entered1.countDown();
            try { release1.await(10, TimeUnit.SECONDS); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            return FakeHttp.ok(200, 10);
        };
        startBlockedRun("m1", entered1); // first request in flight, holding the only permit
        // Semaphore swap while the permit is held: release must go to the SAME semaphore.
        manager.saveSettings(new MonitorDomain.MonitorSettings(7, 1, 1));
        release1.countDown();
        assertTrue(manager.awaitIdle(10, TimeUnit.SECONDS));

        AtomicInteger concurrent = new AtomicInteger(), maxSeen = new AtomicInteger();
        CountDownLatch bothEntered = new CountDownLatch(2), release2 = new CountDownLatch(1);
        http.handler = req -> {
            maxSeen.accumulateAndGet(concurrent.incrementAndGet(), Math::max);
            bothEntered.countDown();
            try { release2.await(10, TimeUnit.SECONDS); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            concurrent.decrementAndGet();
            return FakeHttp.ok(200, 10);
        };
        assertTrue(manager.runNow("m1") || manager.isRunning("m1"));
        assertTrue(manager.runNow("m2") || manager.isRunning("m2"));
        assertFalse(bothEntered.await(2, TimeUnit.SECONDS),
                "with maxConcurrency=1 only one request may be in flight at a time");
        release2.countDown();
        assertTrue(manager.awaitIdle(10, TimeUnit.SECONDS));
        assertEquals(1, maxSeen.get());
    }

    @Test void persistedMaxConcurrencyIsRespectedAfterStart() throws Exception {
        manager.stop();
        store.saveSettings(new MonitorDomain.MonitorSettings(7, 1, 1));
        manager = newManager(store);
        manager.create(cfg("m1", "r1", 60));
        manager.create(cfg("m2", "r2", 60));
        CountDownLatch firstEntered = new CountDownLatch(1), secondEntered = new CountDownLatch(1), release = new CountDownLatch(1);
        AtomicInteger enteredCount = new AtomicInteger();
        http.handler = req -> {
            int n = enteredCount.incrementAndGet();
            if (n == 1) firstEntered.countDown(); else secondEntered.countDown();
            try { release.await(10, TimeUnit.SECONDS); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            return FakeHttp.ok(200, 10);
        };
        assertTrue(manager.runNow("m1") || manager.isRunning("m1"));
        assertTrue(manager.runNow("m2") || manager.isRunning("m2"));
        assertTrue(firstEntered.await(10, TimeUnit.SECONDS));
        assertFalse(secondEntered.await(2, TimeUnit.SECONDS),
                "persisted maxConcurrency=1 must bind immediately after start");
        release.countDown();
        assertTrue(manager.awaitIdle(10, TimeUnit.SECONDS));
    }

    @Test void scenarioEditManualPauseResumeDeleteWhile25sRunInFlight() throws Exception {
        manager.create(cfg("m1", "r1", 5));
        CountDownLatch entered = new CountDownLatch(1), release = new CountDownLatch(1);
        blockSend(entered, release);
        startBlockedRun("m1", entered);
        // User edits the URL (switches to another request), tries a manual run,
        // pauses, resumes, then deletes — all before the original response.
        manager.update("m1", cfg("m1", "r2", 5));
        assertFalse(manager.runNow("m1"), "manual run must be rejected while one is in flight");
        manager.pause("m1");
        manager.resume("m1");
        manager.delete("m1");
        release.countDown();
        assertTrue(manager.awaitIdle(10, TimeUnit.SECONDS));
        assertNull(store.find("m1"));
        assertTrue(manager.history("m1", 10).isEmpty());
        assertFalse(manager.isRunning("m1"));
        assertEquals(1, http.sends.get(), "exactly one HTTP send for the whole scenario");
    }

    @Test void handlerExceptionDoesNotLeakSecretValue() throws Exception {
        manager.create(cfg("m1", "r1", 60));
        http.handler = req -> { throw new RuntimeException("upstream rejected: topsecret123"); };
        assertTrue(manager.runNow("m1"));
        assertTrue(manager.awaitIdle(10, TimeUnit.SECONDS));
        List<MonitorDomain.MonitorRun> runs = manager.history("m1", 1);
        assertEquals(1, runs.size());
        assertEquals(MonitorDomain.Outcome.FAILURE, runs.get(0).outcome());
        assertNotNull(runs.get(0).error());
        assertFalse(runs.get(0).error().contains("topsecret123"), "literal secret must be redacted from history");
    }

    @Test void deleteThenRecreateSameIdOldRunDoesNotPolluteNewMonitor() throws Exception {
        manager.create(cfg("m1", "r1", 5));
        CountDownLatch entered = new CountDownLatch(1), release = new CountDownLatch(1);
        blockSend(entered, release);
        startBlockedRun("m1", entered);
        manager.delete("m1");
        manager.create(new MonitorDomain.MonitorConfig("m1", "Reborn", "r1", 60, 30,
                Set.of(200), 5000, 3, null, null, null, true));
        release.countDown();
        assertTrue(manager.awaitIdle(10, TimeUnit.SECONDS));
        assertEquals("Reborn", store.find("m1").name());
        assertTrue(manager.history("m1", 10).isEmpty(), "old execution must not write into the recreated monitor");
        assertEquals(MonitorDomain.Health.PENDING, manager.state("m1").health());
    }

    @Test void hundredMonitorsNoDuplicatesWithinGlobalLimit() throws Exception {
        // Rely on the 1s tick (no manual runs): create sets nextRunAt=now, so
        // the tick submits all 100; the running guard and the global
        // semaphore are the only things preventing duplicates/overload.
        for (int i = 0; i < 100; i++) {
            manager.create(cfg("mon-" + i, i % 2 == 0 ? "r1" : "r2", 60));
        }
        AtomicInteger concurrent = new AtomicInteger(), maxSeen = new AtomicInteger();
        CountDownLatch fourEntered = new CountDownLatch(1), fifthEntered = new CountDownLatch(1), release = new CountDownLatch(1);
        http.handler = req -> {
            int n = concurrent.incrementAndGet();
            maxSeen.accumulateAndGet(n, Math::max);
            if (n == 4) fourEntered.countDown();
            if (n >= 5) fifthEntered.countDown();
            try { release.await(30, TimeUnit.SECONDS); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            concurrent.decrementAndGet();
            return FakeHttp.ok(200, 1);
        };
        assertTrue(fourEntered.await(30, TimeUnit.SECONDS), "global limit 4 should be saturated");
        assertFalse(fifthEntered.await(2, TimeUnit.SECONDS), "global limit 4 exceeded");
        release.countDown();
        assertTrue(manager.awaitIdle(30, TimeUnit.SECONDS));
        for (int i = 0; i < 100; i++) {
            assertEquals(1, manager.history("mon-" + i, 10).size(), "monitor " + i + " must run exactly once");
        }
        assertTrue(maxSeen.get() <= 4, "global limit 4 exceeded: " + maxSeen.get());
        assertEquals(100, http.sends.get());
    }

}
