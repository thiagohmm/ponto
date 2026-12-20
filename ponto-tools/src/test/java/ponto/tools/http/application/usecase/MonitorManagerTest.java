package ponto.tools.http.application.usecase;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import ponto.tools.http.application.port.in.ManageKeychainSecretUseCase;
import ponto.tools.http.application.port.in.ManageMonitorsUseCase;
import ponto.tools.http.application.port.in.SendHttpRequestUseCase;
import ponto.tools.http.application.port.out.CollectionStorePort;
import ponto.tools.http.application.port.out.HttpClientPort;
import ponto.tools.http.application.port.out.JsonPort;
import ponto.tools.http.application.port.out.MonitorStorePort;
import ponto.tools.http.adapter.out.storage.MonitorStore;
import ponto.tools.http.domain.HttpModels;
import ponto.tools.http.domain.monitor.MonitorDomain;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class MonitorManagerTest {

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
            data.put("name", "c"); data.put("items", List.of(
                    Map.of("id", "r1", "name", "health", "method", "GET", "url", "http://fake/health",
                            "headers", List.of(Map.of("name", "Authorization", "value", "Bearer topsecret123", "enabled", true)),
                            "body", "", "bodyMode", "none", "timeoutSeconds", 30),
                    Map.of("id", "r2", "name", "other", "method", "GET", "url", "http://fake/other",
                            "headers", List.of(), "body", "", "bodyMode", "none", "timeoutSeconds", 30)));
            data.put("environments", List.of()); data.put("activeEnvironmentId", null);
            data.put("collectionVariables", Map.of());
        }
        @Override public Path path() { return Path.of("collection.json"); }
        @Override public long revision() { return 1; }
        @Override public Map<String, Object> load() { return data; }
        @Override public Map<String, Object> save(Map<String, Object> d) { return d; }
    }

    static final class FakeHttp implements HttpClientPort {
        final ConcurrentLinkedQueue<HttpModels.HttpResponse> script = new ConcurrentLinkedQueue<>();
        volatile java.util.function.Function<HttpModels.HttpRequest, HttpModels.HttpResponse> handler;
        @Override public HttpModels.HttpResponse send(HttpModels.HttpRequest req) {
            if (handler != null) return handler.apply(req);
            HttpModels.HttpResponse next = script.poll();
            return next != null ? next : ok(200, 10);
        }
        static HttpModels.HttpResponse ok(int status, long ms) {
            return new HttpModels.HttpResponse(status, "OK", List.of(), "{}", false, "application/json", ms, null);
        }
        static HttpModels.HttpResponse err(String msg) {
            return new HttpModels.HttpResponse(0, "", List.of(), null, false, null, 30000, msg);
        }
    }

    MonitorStorePort store;
    FakeHttp http;
    MonitorManager manager;

    private static MonitorDomain.MonitorConfig cfg(String id, String requestId, int threshold) {
        return new MonitorDomain.MonitorConfig(id, "Mon " + id, requestId, 60, 5, Set.of(200), 5000, threshold, null, null, null, true);
    }

    @BeforeEach void setUp() throws IOException {
        store = new MonitorStore(dir.resolve("monitors.json"));
        http = new FakeHttp();
        SendHttpRequestUseCase send = new SendHttpRequestInteractor(http, null, new FakeSecrets(), null, 1_000_000L, new JacksonJson());
        manager = new MonitorManager(store, new FakeCollection(), send, new JacksonJson());
        manager.start();
    }

    @AfterEach void tearDown() { manager.stop(); }

    private void runAndWait(String id) throws Exception {
        // The tick may legitimately submit first (create sets nextRunAt=now).
        assertTrue(manager.runNow(id) || manager.isRunning(id), "run should be accepted or already scheduled");
        assertTrue(manager.awaitIdle(5, TimeUnit.SECONDS), "run should finish");
    }

    @Test void consecutiveFailuresGoDownThenSuccessRecovers() throws Exception {
        manager.create(cfg("m1", "r1", 2));
        http.script.add(FakeHttp.ok(500, 10));
        runAndWait("m1");
        assertEquals(MonitorDomain.Health.DEGRADED, manager.state("m1").health());
        http.script.add(FakeHttp.ok(500, 10));
        runAndWait("m1");
        assertEquals(MonitorDomain.Health.DOWN, manager.state("m1").health());
        assertEquals(2, manager.state("m1").consecutiveFailures());
        http.script.add(FakeHttp.ok(200, 10));
        runAndWait("m1");
        assertEquals(MonitorDomain.Health.HEALTHY, manager.state("m1").health());
        assertEquals(0, manager.state("m1").consecutiveFailures());
        assertEquals(3, manager.history("m1", 10).size());
    }

    @Test void timeoutIsRecordedAsFailure() throws Exception {
        manager.create(cfg("m1", "r1", 1));
        http.script.add(FakeHttp.err("Read timeout after 5000 ms"));
        runAndWait("m1");
        assertEquals(MonitorDomain.Health.DOWN, manager.state("m1").health());
        assertEquals(MonitorDomain.Outcome.FAILURE, manager.history("m1", 1).get(0).outcome());
    }

    @Test void jsonValidationFailureCountsAsFailure() throws Exception {
        manager.create(new MonitorDomain.MonitorConfig("m1", "Mon", "r1", 60, 5, Set.of(200), 5000, 1,
                "data.status", "ok", null, true));
        http.handler = req -> new HttpModels.HttpResponse(200, "OK", List.of(), "{\"data\":{\"status\":\"down\"}}",
                false, "application/json", 10, null);
        runAndWait("m1");
        assertEquals(MonitorDomain.Health.DOWN, manager.state("m1").health());
        assertEquals("Campo ausente: data.status".equals(manager.history("m1", 1).get(0).validationDetail())
                || manager.history("m1", 1).get(0).validationDetail().contains("down"),
                true, "validation detail should mention mismatch");
    }

    @Test void noOverlapAndManualRunRejectedWhileRunning() throws Exception {
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        http.handler = req -> {
            entered.countDown();
            try { release.await(5, TimeUnit.SECONDS); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            return FakeHttp.ok(200, 10);
        };
        manager.create(cfg("m1", "r1", 3));
        assertTrue(manager.runNow("m1"));
        assertTrue(entered.await(5, TimeUnit.SECONDS));
        assertFalse(manager.runNow("m1"), "second run must be rejected while one is in flight");
        release.countDown();
        assertTrue(manager.awaitIdle(5, TimeUnit.SECONDS));
        assertEquals(1, manager.history("m1", 10).size());
    }

    @Test void differentMonitorsRunConcurrentlyWithinGlobalLimit() throws Exception {
        store.saveSettings(new MonitorDomain.MonitorSettings(7, 2, 1));
        CountDownLatch both = new CountDownLatch(2);
        AtomicInteger concurrent = new AtomicInteger();
        AtomicInteger maxSeen = new AtomicInteger();
        http.handler = req -> {
            maxSeen.accumulateAndGet(concurrent.incrementAndGet(), Math::max);
            both.countDown();
            try { both.await(5, TimeUnit.SECONDS); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            concurrent.decrementAndGet();
            return FakeHttp.ok(200, 10);
        };
        manager.create(cfg("m1", "r1", 3));
        manager.create(cfg("m2", "r2", 3));
        assertTrue(manager.runNow("m1"));
        assertTrue(manager.runNow("m2"));
        assertTrue(manager.awaitIdle(5, TimeUnit.SECONDS));
        assertEquals(2, maxSeen.get(), "monitors must overlap");
        assertEquals(1, manager.history("m1", 10).size());
        assertEquals(1, manager.history("m2", 10).size());
    }

    @Test void deleteDuringExecutionDiscardsResult() throws Exception {
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        http.handler = req -> {
            entered.countDown();
            try { release.await(5, TimeUnit.SECONDS); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            return FakeHttp.ok(200, 10);
        };
        manager.create(cfg("m1", "r1", 3));
        assertTrue(manager.runNow("m1"));
        assertTrue(entered.await(5, TimeUnit.SECONDS));
        manager.delete("m1");
        release.countDown();
        assertTrue(manager.awaitIdle(5, TimeUnit.SECONDS));
        assertNull(store.find("m1"), "deleted monitor must not be resurrected");
        assertTrue(manager.history("m1", 10).isEmpty());
    }

    @Test void pauseDuringExecutionDoesNotOverwritePausedState() throws Exception {
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        http.handler = req -> {
            entered.countDown();
            try { release.await(5, TimeUnit.SECONDS); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            return FakeHttp.ok(200, 10);
        };
        manager.create(cfg("m1", "r1", 3));
        assertTrue(manager.runNow("m1"));
        assertTrue(entered.await(5, TimeUnit.SECONDS));
        manager.pause("m1");
        release.countDown();
        assertTrue(manager.awaitIdle(5, TimeUnit.SECONDS));
        assertEquals(MonitorDomain.Health.PAUSED, manager.state("m1").health());
        assertTrue(manager.history("m1", 10).isEmpty(), "stale run must be discarded");
        assertFalse(manager.runNow("m1"), "paused monitor rejects manual runs");
        manager.resume("m1");
        assertTrue(manager.state("m1").nextRunAt() != null);
    }

    @Test void sensitiveErrorMaterialIsSanitized() throws Exception {
        manager.create(cfg("m1", "r1", 1));
        http.script.add(FakeHttp.err("401 Unauthorized: Bearer topsecret123, password=hunter2"));
        runAndWait("m1");
        String error = manager.history("m1", 1).get(0).error();
        assertNotNull(error);
        assertFalse(error.contains("topsecret123"));
        assertFalse(error.contains("hunter2"));
    }

    @Test void restartRecoversPersistedMonitorsAndRunsOverdueOnce() throws Exception {
        manager.create(cfg("m1", "r1", 3));
        http.script.add(FakeHttp.ok(200, 10));
        runAndWait("m1");
        assertEquals(1, manager.history("m1", 10).size());
        manager.stop();
        // Simulate downtime: next run becomes overdue while the app was off.
        MonitorDomain.MonitorState st = store.state("m1");
        store.updateState("m1", new MonitorDomain.MonitorState(st.health(), st.consecutiveFailures(),
                st.lastRunAt(), Instant.now().minusSeconds(10), st.lastSuccessAt()));
        SendHttpRequestUseCase send = new SendHttpRequestInteractor(http, null, new FakeSecrets(), null, 1_000_000L, new JacksonJson());
        MonitorManager restarted = new MonitorManager(store, new FakeCollection(), send, new JacksonJson());
        try {
            restarted.start();
            long deadline = System.currentTimeMillis() + 6000;
            while (manager.history("m1", 10).size() < 2 && System.currentTimeMillis() < deadline) Thread.sleep(100);
            assertEquals(2, manager.history("m1", 10).size(), "overdue monitor runs once after restart, no duplicates");
        } finally { restarted.stop(); }
    }

    @Test void createRejectsUnknownRequestAndPersistedConfigSurvivesNewStoreInstance() throws Exception {
        assertThrows(IllegalArgumentException.class, () -> manager.create(cfg("bad", "nope", 3)));
        manager.create(cfg("m1", "r1", 3));
        MonitorStore reopened = new MonitorStore(dir.resolve("monitors.json"));
        assertEquals("Mon m1", reopened.find("m1").name());
    }
}
