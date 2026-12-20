package ponto.tools.http.application.usecase.monitoring;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import ponto.tools.http.adapter.out.serde.JacksonJson;
import ponto.tools.http.adapter.out.storage.MonitorStore;
import ponto.tools.http.application.port.in.ManageMonitorsUseCase;
import ponto.tools.http.application.port.in.SendHttpRequestUseCase;
import ponto.tools.http.application.port.out.CollectionStorePort;
import ponto.tools.http.domain.HttpModels;
import ponto.tools.http.domain.MonitorModels;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.*;

class MonitorSchedulerInteractorTest {

    // —— Fakes ——

    record Outcome(int status, long elapsedMs, String error, String body) { }

    static final class FakeSend implements SendHttpRequestUseCase {
        final Queue<Outcome> outcomes = new ConcurrentLinkedQueue<>();
        volatile Outcome fallback = new Outcome(200, 42, null, "{}");
        volatile CountDownLatch started = null;
        volatile CountDownLatch release = null;
        final AtomicInteger calls = new AtomicInteger();
        final Set<String> cancels = ConcurrentHashMap.newKeySet();

        void enqueue(Outcome o) { outcomes.add(o); }
        Outcome next() { Outcome o = outcomes.poll(); return o != null ? o : fallback; }

        @Override
        public SendResult execute(SendCommand cmd) {
            calls.incrementAndGet();
            if (started != null) started.countDown();
            if (release != null) {
                try { release.await(15, TimeUnit.SECONDS); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            }
            Outcome o = next();
            var res = new HttpModels.HttpResponse(o.status(), "OK", List.of(), o.body(),
                    false, "application/json", o.elapsedMs(), o.error());
            return new SendResult(res, cmd.url(), null, 8 * 1024 * 1024, null, null);
        }

        @Override public long defaultMaxBytes() { return 8 * 1024 * 1024; }

        @Override public boolean cancel(String requestId) { cancels.add(requestId); return true; }
    }

    static final class FakeCollection implements CollectionStorePort {
        final Map<String, Object> data;

        FakeCollection(String itemId) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", itemId);
            item.put("name", "Teste");
            item.put("method", "GET");
            item.put("url", "https://example.com/api");
            item.put("headers", List.of());
            item.put("bodyMode", "none");
            item.put("vars", Map.of());
            item.put("secretVars", List.of());
            Map<String, Object> root = new LinkedHashMap<>();
            root.put("items", List.of(item));
            root.put("environments", List.of());
            root.put("collectionVariables", Map.of());
            root.put("activeEnvironmentId", null);
            this.data = root;
        }

        @Override public Path path() { return Path.of("/tmp/fake-collection.json"); }
        @Override public long revision() { return 1L; }
        @Override public Map<String, Object> load() { return data; }
        @Override public Map<String, Object> save(Map<String, Object> d) { return d; }
    }

    // —— Fixture ——

    @TempDir Path dir;

    MonitorStore store;
    FakeSend send;
    MonitorSchedulerInteractor scheduler;

    private static final String ITEM_ID = "item-1";

    @BeforeEach
    void setUp() {
        store = new MonitorStore(dir.resolve("monitors.json"));
        send = new FakeSend();
        scheduler = new MonitorSchedulerInteractor(
                store,
                new MonitorRequestRunner(new FakeCollection(ITEM_ID), send, new JacksonJson()),
                send,
                System::currentTimeMillis,
                100L,   // short tick so deferred manual runs fire
                2_000L);
        scheduler.start();
    }

    @AfterEach
    void tearDown() {
        if (scheduler != null) scheduler.stop();
    }

    // —— Helpers ——

    private Map<String, Object> createMonitor(int intervalSeconds) {
        var cmd = new ManageMonitorsUseCase.MonitorCommand(
                "Teste", ITEM_ID, null, intervalSeconds, 30, 200, 0L, 2, "", null, false);
        return scheduler.create(cmd);
    }

    private Map<String, Object> get(String id) {
        return scheduler.get(id);
    }

    private void waitUntil(BooleanSupplier cond, String desc) {
        long deadline = System.currentTimeMillis() + 15_000;
        while (System.currentTimeMillis() < deadline) {
            try { if (cond.getAsBoolean()) return; } catch (Exception ignored) { }
            try { Thread.sleep(25); } catch (InterruptedException e) { Thread.currentThread().interrupt(); return; }
        }
        fail("timeout waiting for: " + desc);
    }

    private void waitForRuns(String id, int n) {
        waitUntil(() -> get(id) != null && ((Number) get(id).get("totalRuns")).intValue() >= n,
                "runs >= " + n + " for " + id);
    }

    // —— Tests ——

    @Test
    void createRunsImmediatelyAndGoesHealthy() throws Exception {
        Map<String, Object> created = createMonitor(60);
        String id = (String) created.get("id");
        assertNotNull(id);
        waitUntil(() -> get(id) != null && ((Number) get(id).get("lastRunAt")).longValue() > 0, "first run");
        waitUntil(() -> "HEALTHY".equals(get(id).get("state")), "HEALTHY state");
        assertEquals(1, ((Number) get(id).get("totalRuns")).intValue());
        assertTrue(((Number) get(id).get("okRuns")).intValue() >= 1);
    }

    @Test
    void consecutiveFailuresDegradeDownAndRecoveryRestoresHealthy() throws Exception {
        Map<String, Object> created = createMonitor(60);
        String id = (String) created.get("id");
        waitUntil(() -> get(id) != null && ((Number) get(id).get("totalRuns")).intValue() >= 1, "initial run");

        // threshold is 2: first failure → DEGRADED, second → DOWN
        send.enqueue(new Outcome(500, 10, null, ""));
        scheduler.runNow(id);
        waitUntil(() -> "DEGRADED".equals(get(id).get("state")), "DEGRADED after 1 failure");
        assertEquals(1, ((Number) get(id).get("consecutiveFailures")).intValue());

        send.enqueue(new Outcome(500, 10, null, ""));
        scheduler.runNow(id);
        waitUntil(() -> "DOWN".equals(get(id).get("state")), "DOWN after 2 failures");

        send.enqueue(new Outcome(200, 20, null, ""));
        scheduler.runNow(id);
        waitUntil(() -> "HEALTHY".equals(get(id).get("state")), "HEALTHY after recovery");
        assertEquals(0, ((Number) get(id).get("consecutiveFailures")).intValue());
    }

    @Test
    void expectedStatusMismatchIsFailure() throws Exception {
        Map<String, Object> created = createMonitor(60);
        String id = (String) created.get("id");
        waitUntil(() -> get(id) != null && ((Number) get(id).get("totalRuns")).intValue() >= 1, "initial run");

        send.enqueue(new Outcome(404, 10, null, ""));
        scheduler.runNow(id);
        waitUntil(() -> "DEGRADED".equals(get(id).get("state")) || "DOWN".equals(get(id).get("state")), "failure");
        var history = scheduler.history(id, 10);
        var runs = (List<Map<String, Object>>) history.get("runs");
        assertEquals("404", String.valueOf(runs.get(0).get("status")));
        assertFalse(Boolean.TRUE.equals(runs.get(0).get("ok")));
    }

    @Test
    void timeoutErrorIsRecordedAndNotOk() throws Exception {
        Map<String, Object> created = createMonitor(60);
        String id = (String) created.get("id");
        waitUntil(() -> get(id) != null && ((Number) get(id).get("totalRuns")).intValue() >= 1, "initial run");

        send.enqueue(new Outcome(0, 30_000, "Connection timed out after 30s", null));
        scheduler.runNow(id);
        waitUntil(() -> {
            var runs = (List<Map<String, Object>>) scheduler.history(id, 10).get("runs");
            return runs.size() >= 2 && runs.get(0).get("error") != null && !String.valueOf(runs.get(0).get("error")).isBlank();
        }, "timeout error recorded");
        var runs = (List<Map<String, Object>>) scheduler.history(id, 10).get("runs");
        assertFalse(Boolean.TRUE.equals(runs.get(0).get("ok")));
        assertTrue(String.valueOf(runs.get(0).get("error")).toLowerCase().contains("timed out"),
                "error should mention timeout: " + runs.get(0).get("error"));
    }

    @Test
    void noSelfOverlapEvenWithManualRuns() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        send.release = release;
        send.started = new CountDownLatch(1);
        Map<String, Object> created = createMonitor(60);
        String id = (String) created.get("id");

        try {
            assertTrue(send.started.await(10, TimeUnit.SECONDS), "run started");
            scheduler.runNow(id); // must not start a second execution
            Thread.sleep(200);
            assertEquals(1, send.calls.get(), "no self-overlap");
        } finally {
            send.started = null;
            release.countDown();
        }
        waitUntil(() -> get(id) != null && ((Number) get(id).get("totalRuns")).intValue() >= 1, "run finished");
        assertEquals(1, send.calls.get());
    }

    @Test
    void globalConcurrencyLimitIsRespected() throws Exception {
        scheduler.updateSettings(Map.of("maxConcurrent", 1));
        CountDownLatch release = new CountDownLatch(1);
        send.release = release;
        send.started = new CountDownLatch(1);

        Map<String, Object> a = createMonitor(60);
        String aId = (String) a.get("id");
        assertTrue(send.started.await(10, TimeUnit.SECONDS), "A started");

        Map<String, Object> b = createMonitor(60);
        String bId = (String) b.get("id");
        Thread.sleep(200);
        assertEquals(1, send.calls.get(), "B must not start while A is in flight");

        send.started = null;
        release.countDown();
        waitUntil(() -> get(aId) != null && ((Number) get(aId).get("totalRuns")).intValue() >= 1, "A finished");

        // B is due (created with nextRunAt=now) — the tick starts it once the slot is free.
        waitUntil(() -> get(bId) != null && ((Number) get(bId).get("totalRuns")).intValue() >= 1, "B started via tick");
        assertEquals(2, send.calls.get());
    }

    @Test
    void pauseDuringExecutionKeepsHistoryButDoesNotApplyResult() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        send.release = release;
        send.started = new CountDownLatch(1);
        Map<String, Object> created = createMonitor(60);
        String id = (String) created.get("id");
        assertTrue(send.started.await(10, TimeUnit.SECONDS));

        scheduler.setPaused(id, true);
        assertEquals("PAUSED", get(id).get("state"));

        send.started = null;
        release.countDown();
        waitUntil(() -> {
            var runs = (List<Map<String, Object>>) scheduler.history(id, 10).get("runs");
            return runs.size() >= 1;
        }, "history kept after pause");
        assertEquals("PAUSED", get(id).get("state"), "state must stay PAUSED");
        assertEquals(1, ((Number) get(id).get("totalRuns")).intValue());
        assertTrue(send.cancels.contains("monitor_" + id), "in-flight request was cancelled");
    }

    @Test
    void deleteDuringExecutionLeavesNoOrphanResources() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        send.release = release;
        send.started = new CountDownLatch(1);
        Map<String, Object> created = createMonitor(60);
        String id = (String) created.get("id");
        assertTrue(send.started.await(10, TimeUnit.SECONDS));

        assertTrue(scheduler.delete(id));
        assertNull(get(id));
        assertTrue(send.cancels.contains("monitor_" + id));

        send.started = null;
        release.countDown();
        Thread.sleep(300); // let the in-flight task finish and be discarded
        assertNull(get(id));
        assertNull(scheduler.history(id, 10));
    }

    @Test
    void restartPreservesConfigAndHistoryWithoutDuplicatingRuns() throws Exception {
        Map<String, Object> created = createMonitor(60);
        String id = (String) created.get("id");
        waitUntil(() -> get(id) != null && ((Number) get(id).get("totalRuns")).intValue() >= 1, "initial run");
        scheduler.stop();

        MonitorSchedulerInteractor scheduler2 = new MonitorSchedulerInteractor(
                store,
                new MonitorRequestRunner(new FakeCollection(ITEM_ID), send, new JacksonJson()),
                send,
                System::currentTimeMillis,
                60_000L,
                2_000L);
        try {
            Map<String, Object> reloaded = scheduler2.get(id);
            assertNotNull(reloaded);
            assertEquals("Teste", reloaded.get("name"));
            assertEquals(1, ((Number) reloaded.get("totalRuns")).intValue());
            Thread.sleep(300);
            assertEquals(1, send.calls.get(), "restart must not replay runs");
        } finally {
            scheduler2.stop();
        }
        scheduler = scheduler2; // already stopped; @AfterEach tolerates double stop
    }

    @Test
    void restartTriggersSingleCatchUpRunAfterMissedInterval() throws Exception {
        Map<String, Object> created = createMonitor(60);
        String id = (String) created.get("id");
        waitUntil(() -> get(id) != null && ((Number) get(id).get("totalRuns")).intValue() >= 1, "initial run");
        scheduler.stop();

        // Simulate a missed interval: nextRunAt in the past.
        Map<String, Object> data = store.load();
        @SuppressWarnings("unchecked")
        var monitors = (List<Map<String, Object>>) data.get("monitors");
        monitors.get(0).put("nextRunAt", 1L);
        store.save(data);

        MonitorSchedulerInteractor scheduler2 = new MonitorSchedulerInteractor(
                store,
                new MonitorRequestRunner(new FakeCollection(ITEM_ID), send, new JacksonJson()),
                send,
                System::currentTimeMillis,
                50L,   // short tick so the catch-up fires
                2_000L);
        scheduler2.start();
        try {
            waitUntil(() -> send.calls.get() >= 2, "single catch-up run after restart");
            Thread.sleep(300);
            assertEquals(2, send.calls.get(), "exactly one catch-up run, not a cascade");
        } finally {
            scheduler2.stop();
        }
        scheduler = scheduler2;
    }

    @Test
    void availabilityAndP95AreComputedOverRecentRuns() throws Exception {
        Map<String, Object> created = createMonitor(60);
        String id = (String) created.get("id");
        waitUntil(() -> get(id) != null && ((Number) get(id).get("totalRuns")).intValue() >= 1, "initial run");

        // 4 more runs: 3 ok (100, 200, 300ms) + 1 failure (400ms)
        send.enqueue(new Outcome(200, 100, null, ""));
        scheduler.runNow(id);
        waitUntil(() -> get(id) != null && ((Number) get(id).get("totalRuns")).intValue() >= 2, "run 2");
        send.enqueue(new Outcome(200, 200, null, ""));
        scheduler.runNow(id);
        waitUntil(() -> get(id) != null && ((Number) get(id).get("totalRuns")).intValue() >= 3, "run 3");
        send.enqueue(new Outcome(500, 300, null, ""));
        scheduler.runNow(id);
        waitUntil(() -> get(id) != null && ((Number) get(id).get("totalRuns")).intValue() >= 4, "run 4");
        send.enqueue(new Outcome(200, 400, null, ""));
        scheduler.runNow(id);
        waitUntil(() -> get(id) != null && ((Number) get(id).get("totalRuns")).intValue() >= 5, "run 5");

        Map<String, Object> view = get(id);
        double avail = ((Number) view.get("availability24h")).doubleValue();
        // 5 runs: 4 ok (initial + 3 ok) and 1 failure → 80%
        assertEquals(80.0, avail, 0.01);
        double p95 = ((Number) view.get("p95Latency24h")).doubleValue();
        // latencies: 42, 100, 200, 300, 400 → nearest-rank ceil(.95*5)=5 → 400
        assertEquals(400.0, p95, 0.01);
        double avg = ((Number) view.get("avgLatency24h")).doubleValue();
        assertEquals((42 + 100 + 200 + 300 + 400) / 5.0, avg, 0.01);
    }

    @Test
    void sensitiveInfoInErrorsIsSanitizedBeforePersisting() throws Exception {
        Map<String, Object> created = createMonitor(60);
        String id = (String) created.get("id");
        waitUntil(() -> get(id) != null && ((Number) get(id).get("totalRuns")).intValue() >= 1, "initial run");

        send.enqueue(new Outcome(0, 10, "Authorization: Bearer sk_live_9f8e7d6c5b4a failed to connect", null));
        scheduler.runNow(id);
        waitUntil(() -> {
            var runs = (List<Map<String, Object>>) scheduler.history(id, 10).get("runs");
            return runs.size() >= 2;
        }, "run recorded");

        var runs = (List<Map<String, Object>>) scheduler.history(id, 10).get("runs");
        String error = String.valueOf(runs.get(0).get("error"));
        assertFalse(error.contains("sk_live_9f8e7d6c5b4a"), "token leaked in error: " + error);

        // The persisted file must also be clean.
        try {
            String text = java.nio.file.Files.readString(dir.resolve("monitors.json"));
            assertFalse(text.contains("sk_live_9f8e7d6c5b4a"), "token leaked in persisted file");
        } catch (IOException ignored) { }
    }

    @Test
    void validationFailureIsRecordedAsNotOk() throws Exception {
        var cmd = new ManageMonitorsUseCase.MonitorCommand(
                "JSON", ITEM_ID, null, 60, 30, 200, 0L, 2, "data.status", "ok", true);
        Map<String, Object> created = scheduler.create(cmd);
        String id = (String) created.get("id");
        waitUntil(() -> get(id) != null && ((Number) get(id).get("totalRuns")).intValue() >= 1, "initial run");
        send.enqueue(new Outcome(200, 10, null, "{\"data\":{\"status\":\"fail\"}}"));
        scheduler.runNow(id);
        waitUntil(() -> {
            var runs = (List<Map<String, Object>>) scheduler.history(id, 10).get("runs");
            return runs.size() >= 2;
        }, "validation failure recorded");
        var runs = (List<Map<String, Object>>) scheduler.history(id, 10).get("runs");
        assertEquals(Boolean.FALSE, runs.get(0).get("validationOk"));
    }

    @Test
    void historyIsPrunedToConfiguredLimit() throws Exception {
        scheduler.updateSettings(Map.of("maxConcurrent", 10, "historyLimit", 50));
        Map<String, Object> created = createMonitor(60);
        String id = (String) created.get("id");
        waitUntil(() -> get(id) != null && ((Number) get(id).get("totalRuns")).intValue() >= 1, "initial run");
        for (int i = 0; i < 52; i++) {
            final int expected = Math.min(1 + i + 1, 50);
            scheduler.runNow(id);
            waitUntil(() -> get(id) != null && ((Number) get(id).get("totalRuns")).intValue() >= expected,
                    "run " + (i + 2));
        }
        waitUntil(() -> get(id) != null && ((Number) get(id).get("totalRuns")).intValue() == 50, "pruned to 50");
    }

    @Test
    void updateRearmsScheduleAndKeepsHealthState() throws Exception {
        Map<String, Object> created = createMonitor(60);
        String id = (String) created.get("id");
        waitUntil(() -> "HEALTHY".equals(get(id).get("state")), "healthy");

        var cmd = new ManageMonitorsUseCase.MonitorCommand(
                "Teste", ITEM_ID, null, 10, 45, 200, 0L, 3, "", null, false);
        Map<String, Object> updated = scheduler.update(id, cmd);
        assertEquals(10, ((Number) updated.get("intervalSeconds")).intValue());
        assertEquals(45, ((Number) updated.get("timeoutSeconds")).intValue());
        assertEquals(3, ((Number) updated.get("failureThreshold")).intValue());
        assertEquals("HEALTHY", get(id).get("state"));
    }

    @Test
    void createRejectsInvalidInput() throws Exception {
        assertThrows(IllegalArgumentException.class, () ->
                scheduler.create(new ManageMonitorsUseCase.MonitorCommand("", ITEM_ID, null, 60, 30, 200, 0L, 2, "", null, false)));
        assertThrows(IllegalArgumentException.class, () ->
                scheduler.create(new ManageMonitorsUseCase.MonitorCommand("X", ITEM_ID, null, 1, 30, 200, 0L, 2, "", null, false)));
        assertThrows(IllegalArgumentException.class, () ->
                scheduler.create(new ManageMonitorsUseCase.MonitorCommand("X", "does-not-exist", null, 60, 30, 200, 0L, 2, "", null, false)));
        assertThrows(IllegalArgumentException.class, () ->
                scheduler.create(new ManageMonitorsUseCase.MonitorCommand("X", ITEM_ID, null, 60, 30, 200, 0L, 2, "", "ok", true)));
    }

    @Test
    void settingsAreClampedToAllowedRange() throws Exception {
        Map<String, Object> out = scheduler.updateSettings(Map.of("maxConcurrent", 99, "historyLimit", 1));
        assertEquals(MonitorModels.MAX_CONCURRENT_LIMIT, ((Number) out.get("maxConcurrent")).intValue());
        assertEquals(50, ((Number) out.get("historyLimit")).intValue());
    }

    @Test
    void resumeReArmsImmediateRun() throws Exception {
        Map<String, Object> created = createMonitor(60);
        String id = (String) created.get("id");
        waitUntil(() -> get(id) != null && ((Number) get(id).get("totalRuns")).intValue() >= 1, "initial run");

        scheduler.setPaused(id, true);
        assertEquals("PAUSED", get(id).get("state"));

        int callsBefore = send.calls.get();
        scheduler.setPaused(id, false);
        waitUntil(() -> send.calls.get() > callsBefore, "immediate run after resume");
        waitUntil(() -> get(id) != null && ((Number) get(id).get("totalRuns")).intValue() >= 2, "resumed run recorded");
    }
}
