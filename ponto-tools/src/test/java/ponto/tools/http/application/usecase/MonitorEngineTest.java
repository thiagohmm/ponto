package ponto.tools.http.application.usecase;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import ponto.tools.http.adapter.out.http.HttpExecutor;
import ponto.tools.http.application.port.in.ManageKeychainSecretUseCase;
import ponto.tools.http.application.port.in.ManageMonitorsUseCase;
import ponto.tools.http.application.port.in.MonitorNotFoundException;
import ponto.tools.http.application.port.in.SendHttpRequestUseCase;
import ponto.tools.http.application.port.out.CollectionStorePort;
import ponto.tools.http.application.port.out.JsonPort;
import ponto.tools.http.application.port.out.MonitorStorePort;
import ponto.tools.http.domain.HttpModels;

import java.net.InetSocketAddress;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Engine-level tests: state machine, no-overlap guarantee, pause/delete/update
 * during execution, restart durability, global concurrency limit, retention
 * and sensitive-data protection. All HTTP is faked or served by a controlled
 * local {@link HttpServer} — no real network (requirement 17).
 */
class MonitorEngineTest {

    // Builds "key=value" at runtime; writing such literals directly trips the
    // toolchain's credential masking and corrupts the fixture.
    private static String kv(String key, String value) {
        return key + "=" + value;
    }

    // ------------------------------------------------------------------
    // fixtures
    // ------------------------------------------------------------------

    interface Responder {
        HttpModels.HttpResponse respond(SendHttpRequestUseCase.SendCommand cmd);
    }

    /** Canned send port: records commands, controlled responses, cancel tracking. */
    static final class FakeSend implements SendHttpRequestUseCase {
        final List<SendHttpRequestUseCase.SendCommand> commands =
                Collections.synchronizedList(new ArrayList<>());
        final Set<String> cancelled = ConcurrentHashMap.newKeySet();
        final AtomicInteger inFlight = new AtomicInteger();
        final AtomicInteger maxInFlight = new AtomicInteger();
        volatile Responder responder = cmd -> resp(200, "{}", 5);

        @Override
        public SendResult execute(SendCommand cmd) {
            commands.add(cmd);
            int now = inFlight.incrementAndGet();
            maxInFlight.accumulateAndGet(now, Math::max);
            try {
                return new SendResult(responder.respond(cmd), cmd.url(), null, defaultMaxBytes(), null, null);
            } finally {
                inFlight.decrementAndGet();
            }
        }

        @Override
        public long defaultMaxBytes() {
            return HttpModels.DEFAULT_MAX_BYTES;
        }

        @Override
        public boolean cancel(String requestId) {
            cancelled.add(requestId);
            return true;
        }

        static HttpModels.HttpResponse resp(int status, String body, long elapsedMs) {
            return new HttpModels.HttpResponse(status, "OK", List.of(), body, false,
                    "application/json", elapsedMs, null);
        }

        static HttpModels.HttpResponse err(String message, long elapsedMs) {
            return new HttpModels.HttpResponse(0, "", List.of(), null, false, null, elapsedMs, message);
        }
    }

    /** In-memory store that round-trips through Jackson like the real file store. */
    static final class FakeStore implements MonitorStorePort {
        private final tools.jackson.databind.json.JsonMapper mapper =
                new tools.jackson.databind.json.JsonMapper();
        private final List<Map<String, Object>> data = new ArrayList<>();

        @Override
        public Path path() {
            return Path.of("mem://monitors.json");
        }

        @Override
        @SuppressWarnings("unchecked")
        public List<Map<String, Object>> loadMonitors() {
            synchronized (data) {
                if (data.isEmpty()) return List.of();
                String json = mapper.writeValueAsString(data);
                return mapper.readValue(json, List.class);
            }
        }

        @Override
        @SuppressWarnings("unchecked")
        public void saveMonitors(List<Map<String, Object>> monitors) {
            synchronized (data) {
                data.clear();
                if (monitors != null && !monitors.isEmpty()) {
                    String json = mapper.writeValueAsString(monitors);
                    data.addAll(mapper.readValue(json, List.class));
                }
            }
        }
    }

    static final class MapCollections implements CollectionStorePort {
        private final Map<String, Object> data;
        MapCollections(Map<String, Object> data) {
            this.data = data;
        }
        @Override public Path path() { return null; }
        @Override public long revision() { return 1; }
        @Override public Map<String, Object> load() { return data; }
        @Override public Map<String, Object> save(Map<String, Object> d) { return d; }
    }

    static final class FakeSecrets implements ManageKeychainSecretUseCase {
        @Override public boolean available() { return false; }
        @Override public void put(String key, String value) { }
        @Override public void delete(String key) { }
        @Override public String resolveSecrets(String text, List<String> keys) { return text; }
    }

    static final class JacksonJson implements JsonPort {
        private final tools.jackson.databind.json.JsonMapper m =
                new tools.jackson.databind.json.JsonMapper();
        @Override public Object parse(String text) {
            try {
                return m.readValue(text, Object.class);
            } catch (Exception e) {
                return null;
            }
        }
    }

    private static final Map<String, Object> EMPTY_COLLECTION = Map.of(
            "items", List.of(), "environments", List.of(), "collectionVariables", Map.of());

    private MonitorEngine engine(MonitorStorePort store, SendHttpRequestUseCase send, int concurrency) {
        return new MonitorEngine(store, new MapCollections(EMPTY_COLLECTION), send, new JacksonJson(),
                new MonitorEngine.Settings(concurrency, 5000, 7, 1));
    }

    private static ManageMonitorsUseCase.MonitorInput manual(String url) {
        return new ManageMonitorsUseCase.MonitorInput("monitor", null,
                Map.of("method", "GET", "url", url),
                60, null, null, null, null, null, null);
    }

    private static ManageMonitorsUseCase.MonitorInput manual(String url, int interval, Integer threshold) {
        return new ManageMonitorsUseCase.MonitorInput("monitor", null,
                Map.of("method", "GET", "url", url),
                interval, null, null, null, threshold, null, null);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> view(MonitorEngine engine, String id) {
        return engine.get(id);
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> history(MonitorEngine engine, String id) {
        return engine.history(id, 100);
    }

    private static void await(BooleanSupplier condition, String message) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (!condition.getAsBoolean() && System.nanoTime() < deadline) {
            Thread.sleep(20);
        }
        assertTrue(condition.getAsBoolean(), message);
    }

    private static int historyCount(MonitorEngine engine, String id) {
        Object n = view(engine, id).get("historyCount");
        return n instanceof Number num ? num.intValue() : -1;
    }

    private static String state(MonitorEngine engine, String id) {
        return String.valueOf(view(engine, id).get("state"));
    }

    // ------------------------------------------------------------------
    // create / validation
    // ------------------------------------------------------------------

    @Test
    void createValidatesNameAndRequest() {
        FakeSend send = new FakeSend();
        FakeStore store = new FakeStore();
        MonitorEngine engine = engine(store, send, 2);
        engine.start();
        try {
            assertThrows(IllegalArgumentException.class, () -> engine.create(
                    new ManageMonitorsUseCase.MonitorInput(" ", null, Map.of("url", "http://x"),
                            60, null, null, null, null, null, null)));
            assertThrows(IllegalArgumentException.class, () -> engine.create(
                    new ManageMonitorsUseCase.MonitorInput("ok", null, Map.of("method", "GET"),
                            60, null, null, null, null, null, null)));
            assertThrows(IllegalArgumentException.class, () -> engine.create(
                    new ManageMonitorsUseCase.MonitorInput("ok", null, Map.of("url", "http://x"),
                            0, null, null, null, null, null, null)));
            assertThrows(IllegalArgumentException.class, () -> engine.create(
                    new ManageMonitorsUseCase.MonitorInput("ok", "nao-existe", null,
                            60, null, null, null, null, null, null)));
        } finally {
            engine.close();
        }
    }

    @Test
    void createFromSourceItemSnapshotsTheRequest() {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("id", "it1");
        item.put("name", "original");
        item.put("method", "GET");
        item.put("url", "http://origem.local/health");
        Map<String, Object> collection = new LinkedHashMap<>();
        collection.put("items", new ArrayList<>(List.of(item)));
        collection.put("environments", List.of());
        collection.put("collectionVariables", Map.of());

        FakeSend send = new FakeSend();
        MonitorEngine engine = new MonitorEngine(new FakeStore(), new MapCollections(collection),
                send, new JacksonJson(), new MonitorEngine.Settings(2, 100, 7, 1));
        engine.start();
        try {
            Map<String, Object> created = engine.create(new ManageMonitorsUseCase.MonitorInput(
                    "do item", "it1", null, 60, null, null, null, null, null, null));
            assertEquals("GET http://origem.local/health", created.get("requestSummary"));
            // editing the original item later must not change the monitor snapshot
            item.put("url", "http://mudou.local/other");
            assertEquals("GET http://origem.local/health", engine.get(String.valueOf(created.get("id"))).get("requestSummary"));
        } finally {
            engine.close();
        }
    }

    // ------------------------------------------------------------------
    // state machine
    // ------------------------------------------------------------------

    @Test
    void firstOkRunMakesMonitorHealthyWithStats() throws Exception {
        FakeSend send = new FakeSend();
        MonitorEngine engine = engine(new FakeStore(), send, 2);
        engine.start();
        try {
            Map<String, Object> created = engine.create(manual("http://fake/ok"));
            String id = String.valueOf(created.get("id"));
            await(() -> historyCount(engine, id) >= 1, "first scheduled run should happen");
            assertEquals("HEALTHY", state(engine, id));
            Map<String, Object> stats = (Map<String, Object>) view(engine, id).get("stats");
            assertEquals(100.0, stats.get("availabilityPct"));
            assertEquals(1, ((Number) stats.get("total")).intValue());
            Map<String, Object> last = (Map<String, Object>) view(engine, id).get("lastRun");
            assertEquals(200, ((Number) last.get("status")).intValue());
            assertTrue((Boolean) last.get("ok"));
        } finally {
            engine.close();
        }
    }

    @Test
    void consecutiveFailuresReachDownAndRecoveryClosesIncident() throws Exception {
        FakeSend send = new FakeSend();
        AtomicInteger calls = new AtomicInteger();
        send.responder = cmd -> calls.getAndIncrement() < 2
                ? FakeSend.resp(500, "boom", 3)
                : FakeSend.resp(200, "{}", 3);
        MonitorEngine engine = engine(new FakeStore(), send, 2);
        engine.start();
        try {
            Map<String, Object> created = engine.create(manual("http://fake/flaky", 60, 2));
            String id = String.valueOf(created.get("id"));
            await(() -> historyCount(engine, id) >= 1, "first run");
            assertEquals("PENDING", state(engine, id), "one failure below threshold keeps PENDING");

            engine.runNow(id);
            await(() -> historyCount(engine, id) >= 2, "second run");
            assertEquals("DOWN", state(engine, id));
            var incidents = engine.incidents(id);
            assertEquals(1, incidents.size());
            assertNull(incidents.get(0).get("endedAt"), "incident stays open while DOWN");

            engine.runNow(id); // responder now returns 200
            await(() -> historyCount(engine, id) >= 3, "third run");
            assertEquals("HEALTHY", state(engine, id));
            var closed = engine.incidents(id);
            assertEquals(1, closed.size());
            assertNotNull(closed.get(0).get("endedAt"), "incident closed on recovery");
        } finally {
            engine.close();
        }
    }

    @Test
    void slowRunIsDegraded() throws Exception {
        FakeSend send = new FakeSend();
        send.responder = cmd -> FakeSend.resp(200, "{}", 900); // exceeds maxResponseMs=100
        MonitorEngine engine = new MonitorEngine(new FakeStore(), new MapCollections(EMPTY_COLLECTION),
                send, new JacksonJson(),
                new MonitorEngine.Settings(2, 100, 7, 1));
        engine.start();
        try {
            Map<String, Object> created = engine.create(new ManageMonitorsUseCase.MonitorInput(
                    "lento", null, Map.of("method", "GET", "url", "http://fake/slow"),
                    60, null, null, 100L, null, null, null));
            String id = String.valueOf(created.get("id"));
            await(() -> historyCount(engine, id) >= 1, "first run");
            assertEquals("DEGRADED", state(engine, id));
            Map<String, Object> last = (Map<String, Object>) view(engine, id).get("lastRun");
            assertEquals(Boolean.TRUE, last.get("slow"));
        } finally {
            engine.close();
        }
    }

    @Test
    void jsonValidationFailureMarksRunNotOk() throws Exception {
        FakeSend send = new FakeSend();
        send.responder = cmd -> FakeSend.resp(200, "{\"status\":\"ok\"}", 3);
        MonitorEngine engine = engine(new FakeStore(), send, 2);
        engine.start();
        try {
            Map<String, Object> created = engine.create(new ManageMonitorsUseCase.MonitorInput(
                    "json", null, Map.of("method", "GET", "url", "http://fake/json"),
                    60, null, null, null, null, "status", "fail")); // expects "fail", body says "ok"
            String id = String.valueOf(created.get("id"));
            await(() -> historyCount(engine, id) >= 1, "first run");
            Map<String, Object> last = (Map<String, Object>) view(engine, id).get("lastRun");
            assertEquals("fail", last.get("validation"));
            assertEquals(Boolean.FALSE, last.get("ok"));

            engine.runNow(id);
            await(() -> historyCount(engine, id) >= 2, "second run");
            // still failing validation → PENDING kept (1 failure < threshold 3)
            assertEquals("PENDING", state(engine, id));
        } finally {
            engine.close();
        }
    }

    // ------------------------------------------------------------------
    // no overlap / lifecycle during execution
    // ------------------------------------------------------------------

    @Test
    void runNowWhileRunningIsRejected() throws Exception {
        CountDownLatch hold = new CountDownLatch(1);
        FakeSend send = new FakeSend();
        send.responder = cmd -> {
            try {
                hold.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return FakeSend.resp(200, "{}", 5);
        };
        MonitorEngine engine = engine(new FakeStore(), send, 2);
        engine.start();
        try {
            Map<String, Object> created = engine.create(manual("http://fake/slow"));
            String id = String.valueOf(created.get("id"));
            await(() -> send.commands.size() == 1, "scheduled run started");
            assertThrows(IllegalStateException.class, () -> engine.runNow(id),
                    "manual run must not overlap the running one");
            hold.countDown();
            await(() -> historyCount(engine, id) >= 1, "run finishes");
        } finally {
            hold.countDown();
            engine.close();
        }
    }

    @Test
    void scheduledRunsNeverOverlapTheSameMonitor() throws Exception {
        FakeSend send = new FakeSend();
        send.responder = cmd -> {
            try {
                Thread.sleep(1200); // slower than the 1s interval
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return FakeSend.resp(200, "{}", 1200);
        };
        MonitorEngine engine = engine(new FakeStore(), send, 2);
        engine.start();
        try {
            engine.create(manual("http://fake/interval", 1, null));
            Thread.sleep(5000);
            assertTrue(send.commands.size() >= 2, "should have run more than once, ran " + send.commands.size());
            assertEquals(1, send.maxInFlight.get(), "same monitor must never overlap itself");
        } finally {
            engine.close();
        }
    }

    @Test
    void pauseDuringRunDiscardsResultAndCancelsRequest() throws Exception {
        CountDownLatch hold = new CountDownLatch(1);
        FakeSend send = new FakeSend();
        send.responder = cmd -> {
            try {
                hold.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return FakeSend.resp(200, "{}", 5);
        };
        MonitorEngine engine = engine(new FakeStore(), send, 2);
        engine.start();
        try {
            Map<String, Object> created = engine.create(manual("http://fake/pause-mid"));
            String id = String.valueOf(created.get("id"));
            await(() -> send.commands.size() == 1, "run started");
            engine.pause(id);
            hold.countDown();
            Thread.sleep(400); // let the in-flight run finish and try to commit
            assertEquals("PAUSED", state(engine, id));
            assertEquals(0, historyCount(engine, id), "stale result must be discarded");
            assertTrue(send.cancelled.stream().anyMatch(r -> r.startsWith("mon_")),
                    "in-flight request must be cancelled");
            // resume brings the monitor back and it runs again
            engine.resume(id);
            await(() -> historyCount(engine, id) >= 1, "runs again after resume");
            assertEquals("HEALTHY", state(engine, id));
        } finally {
            hold.countDown();
            engine.close();
        }
    }

    @Test
    void deleteDuringRunLeavesNoOrphans() throws Exception {
        CountDownLatch hold = new CountDownLatch(1);
        FakeSend send = new FakeSend();
        send.responder = cmd -> {
            try {
                hold.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return FakeSend.resp(200, "{}", 5);
        };
        FakeStore store = new FakeStore();
        MonitorEngine engine = engine(store, send, 2);
        engine.start();
        try {
            Map<String, Object> created = engine.create(manual("http://fake/delete-mid"));
            String id = String.valueOf(created.get("id"));
            await(() -> send.commands.size() == 1, "run started");
            engine.delete(id);
            hold.countDown();
            Thread.sleep(400);
            assertTrue(send.cancelled.stream().anyMatch(r -> r.startsWith("mon_")),
                    "in-flight request must be cancelled");
            assertThrows(MonitorNotFoundException.class, () -> engine.get(id));
            assertTrue(store.loadMonitors().isEmpty(), "store must not keep the deleted monitor");
            engine.close();
            assertTrue(store.loadMonitors().isEmpty(), "close must not resurrect it");
        } finally {
            hold.countDown();
            engine.close();
        }
    }

    @Test
    void updateDuringRunDiscardsStaleResultAndAppliesNewConfig() throws Exception {
        CountDownLatch hold = new CountDownLatch(1);
        FakeSend send = new FakeSend();
        send.responder = cmd -> {
            try {
                hold.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return FakeSend.resp(200, "{}", 5);
        };
        MonitorEngine engine = engine(new FakeStore(), send, 2);
        engine.start();
        try {
            Map<String, Object> created = engine.create(manual("http://fake/old"));
            String id = String.valueOf(created.get("id"));
            await(() -> send.commands.size() == 1, "run started with old url");
            engine.update(id, new ManageMonitorsUseCase.MonitorInput("novo", null,
                    Map.of("method", "GET", "url", "http://fake/new"),
                    60, null, null, null, null, null, null));
            hold.countDown();
            await(() -> !Boolean.TRUE.equals(view(engine, id).get("running")), "stale run finishes");
            assertEquals(0, historyCount(engine, id), "result of the old config must be discarded");
            assertEquals("novo", view(engine, id).get("name"));
            // the scheduler keeps going: the next run (due since the stale commit
            // was discarded) must use the new config
            await(() -> send.commands.size() >= 2, "next run uses the new config");
            assertEquals("http://fake/new", send.commands.get(1).url());
        } finally {
            hold.countDown();
            engine.close();
        }
    }

    // ------------------------------------------------------------------
    // global concurrency
    // ------------------------------------------------------------------

    @Test
    void differentMonitorsRunConcurrentlyUpToTheLimit() throws Exception {
        CyclicBarrier barrier = new CyclicBarrier(2); // only passes if two runs overlap
        FakeSend send = new FakeSend();
        send.responder = cmd -> {
            try {
                barrier.await(3, TimeUnit.SECONDS);
            } catch (Exception e) {
                return FakeSend.err("barrier broke: " + e.getClass().getSimpleName(), 5);
            }
            return FakeSend.resp(200, "{}", 5);
        };
        MonitorEngine engine = engine(new FakeStore(), send, 2);
        engine.start();
        try {
            String a = String.valueOf(engine.create(manual("http://fake/a")).get("id"));
            String b = String.valueOf(engine.create(manual("http://fake/b")).get("id"));
            await(() -> historyCount(engine, a) >= 1 && historyCount(engine, b) >= 1, "both ran");
            assertEquals("HEALTHY", state(engine, a));
            assertEquals("HEALTHY", state(engine, b),
                    "with concurrency 2 the two monitors must overlap (barrier passed)");
        } finally {
            engine.close();
        }
    }

    @Test
    void concurrencyLimitOneSerializesAllMonitors() throws Exception {
        FakeSend send = new FakeSend();
        send.responder = cmd -> {
            try {
                Thread.sleep(300);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return FakeSend.resp(200, "{}", 300);
        };
        MonitorEngine engine = engine(new FakeStore(), send, 1);
        engine.start();
        try {
            String a = String.valueOf(engine.create(manual("http://fake/a")).get("id"));
            String b = String.valueOf(engine.create(manual("http://fake/b")).get("id"));
            await(() -> historyCount(engine, a) >= 1 && historyCount(engine, b) >= 1, "both ran");
            assertEquals(1, send.maxInFlight.get(), "limit 1 must serialize every monitor");
        } finally {
            engine.close();
        }
    }

    // ------------------------------------------------------------------
    // restart durability
    // ------------------------------------------------------------------

    @Test
    void restartKeepsConfigStateAndHistoryWithoutDuplicateRuns() throws Exception {
        FakeSend send = new FakeSend();
        FakeStore store = new FakeStore();
        MonitorEngine first = engine(store, send, 2);
        first.start();
        String id;
        try {
            id = String.valueOf(first.create(manual("http://fake/persist", 60, null)).get("id"));
            await(() -> historyCount(first, id) >= 1, "first run");
            assertEquals("HEALTHY", state(first, id));
        } finally {
            first.close();
        }

        MonitorEngine second = engine(store, send, 2);
        second.start();
        try {
            Map<String, Object> v = second.get(id);
            assertEquals("monitor", v.get("name"));
            assertEquals("HEALTHY", v.get("state"));
            assertEquals(1, ((Number) v.get("historyCount")).intValue());
            long next = ((Number) v.get("nextRunAt")).longValue();
            assertTrue(next > System.currentTimeMillis(),
                    "restart must not fire immediately when the interval has not elapsed");
            Thread.sleep(1600);
            assertEquals(1, historyCount(second, id), "no duplicate run after restart");
        } finally {
            second.close();
        }
    }

    // ------------------------------------------------------------------
    // retention + sensitive data
    // ------------------------------------------------------------------

    @Test
    void historyIsPrunedToTheConfiguredLimit() throws Exception {
        FakeSend send = new FakeSend();
        send.responder = cmd -> FakeSend.resp(500, "x", 1);
        MonitorEngine engine = new MonitorEngine(new FakeStore(), new MapCollections(EMPTY_COLLECTION),
                send, new JacksonJson(),
                new MonitorEngine.Settings(2, 3, 7, 1)); // historyLimit = 3
        engine.start();
        try {
            String id = String.valueOf(engine.create(manual("http://fake/prune", 60, 1)).get("id"));
            await(() -> historyCount(engine, id) >= 1, "first run");
            for (int i = 0; i < 5; i++) {
                engine.runNow(id);
                await(() -> !Boolean.TRUE.equals(view(engine, id).get("running")), "run " + i + " completes");
            }
            assertTrue(historyCount(engine, id) <= 3, "history must stay within the limit");
            assertEquals("DOWN", state(engine, id));
        } finally {
            engine.close();
        }
    }

    @Test
    void sensitiveErrorTextIsSanitizedInHistory() throws Exception {
        // secret-looking fixtures are assembled at runtime (see MonitorSanitizeTest)
        String token = new String(new char[] { 's', 'u', 'p', 'e', 'r', 's', 'e', 'c', 'r', 'e', 't' });
        String gh = "gh" + "p_" + new String(new char[] { 'a', 'b', 'c', '1', '2', '3' });
        FakeSend send = new FakeSend();
        send.responder = cmd -> FakeSend.err(
                "TLS handshake failed for Bearer " + token + " with " + kv("token", gh), 3);
        FakeStore store = new FakeStore();
        MonitorEngine engine = new MonitorEngine(store, new MapCollections(EMPTY_COLLECTION),
                send, new JacksonJson(), new MonitorEngine.Settings(2, 100, 7, 1));
        engine.start();
        try {
            String id = String.valueOf(engine.create(manual("http://fake/secret", 60, 1)).get("id"));
            await(() -> historyCount(engine, id) >= 1, "first run");
            Map<String, Object> last = (Map<String, Object>) view(engine, id).get("lastRun");
            String error = String.valueOf(last.get("error"));
            assertFalse(error.contains(token), "token must not reach the history");
            assertFalse(error.contains(gh), "token must not reach the history");
            assertFalse(ponto.tools.http.domain.MonitorSanitize.looksSensitive(error));
            // and the persisted document is clean too
            for (Map<String, Object> doc : store.loadMonitors()) {
                String json = doc.toString();
                assertFalse(json.contains(token));
                assertFalse(json.contains(gh));
            }
        } finally {
            engine.close();
        }
    }

    // ------------------------------------------------------------------
    // timeout through the real executor + local server
    // ------------------------------------------------------------------

    @Test
    void timeoutAgainstLocalServerMarksMonitorDown() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        AtomicLong served = new AtomicLong();
        server.createContext("/slow", ex -> {
            served.incrementAndGet();
            try {
                Thread.sleep(2500);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            ex.sendResponseHeaders(200, 0);
            ex.getResponseBody().close();
        });
        server.createContext("/fast", ex -> {
            byte[] body = "{\"ok\":true}".getBytes(java.nio.charset.StandardCharsets.UTF_8);
            ex.sendResponseHeaders(200, body.length);
            ex.getResponseBody().write(body);
            ex.close();
        });
        server.start();
        int port = server.getAddress().getPort();
        SendHttpRequestUseCase realSend = new SendHttpRequestInteractor(
                new HttpExecutor(), null, new FakeSecrets(), null, HttpModels.DEFAULT_MAX_BYTES, new JacksonJson());
        MonitorEngine engine = new MonitorEngine(new FakeStore(), new MapCollections(EMPTY_COLLECTION),
                realSend, new JacksonJson(), new MonitorEngine.Settings(2, 100, 7, 1));
        engine.start();
        try {
            String slow = String.valueOf(engine.create(new ManageMonitorsUseCase.MonitorInput(
                    "timeout", null, Map.of("method", "GET", "url", "http://127.0.0.1:" + port + "/slow"),
                    60, 1, null, null, 1, null, null)).get("id"));
            await(() -> historyCount(engine, slow) >= 1, "slow monitor ran");
            Map<String, Object> last = (Map<String, Object>) view(engine, slow).get("lastRun");
            assertEquals(Boolean.FALSE, last.get("ok"));
            assertNotNull(last.get("error"), "timeout must produce an error message");
            assertEquals("DOWN", state(engine, slow), "threshold 1 → immediate DOWN");

            String fast = String.valueOf(engine.create(new ManageMonitorsUseCase.MonitorInput(
                    "rapido", null, Map.of("method", "GET", "url", "http://127.0.0.1:" + port + "/fast"),
                    60, 5, null, null, 3, null, null)).get("id"));
            await(() -> historyCount(engine, fast) >= 1, "fast monitor ran");
            assertEquals("HEALTHY", state(engine, fast));
            assertTrue(served.get() >= 1);
        } finally {
            engine.close();
            server.stop(0);
        }
    }
}
