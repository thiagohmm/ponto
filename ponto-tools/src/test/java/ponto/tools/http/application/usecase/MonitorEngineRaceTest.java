package ponto.tools.http.application.usecase;

import org.junit.jupiter.api.Test;
import ponto.tools.http.application.port.in.ManageKeychainSecretUseCase;
import ponto.tools.http.application.port.in.ManageMonitorsUseCase;
import ponto.tools.http.application.port.in.MonitorNotFoundException;
import ponto.tools.http.application.port.in.SendHttpRequestUseCase;
import ponto.tools.http.application.port.out.CollectionStorePort;
import ponto.tools.http.application.port.out.JsonPort;
import ponto.tools.http.application.port.out.MonitorStorePort;
import ponto.tools.http.domain.HttpModels;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Race-condition tests for the availability engine under the scenario from the
 * review: a monitor held mid-run (the "25s" execution) while the user changes
 * the URL, fires a manual run, pauses, resumes and deletes it — with many other
 * monitors saturating the pool.
 *
 * <p>The key defect these reproduce: {@code tick()} reserves a run slot and
 * enqueues the task, but {@code execute()} used to fire the HTTP request
 * <em>without re-checking</em> the generation/state under the engine lock. With
 * a bounded pool a task can sit in the queue for a while; if the monitor is
 * paused/updated/deleted while queued, the task still fired an orphan request
 * (cancel is a no-op before the request starts). These tests fail before the
 * fix and pass after.
 *
 * <p>Synchronisation is deterministic: blocking responders parked on
 * {@link CountDownLatch}s plus condition-based {@code await}. No arbitrary
 * sleeps are used to order events. All HTTP is faked — no real network.
 */
class MonitorEngineRaceTest {

    // ------------------------------------------------------------------
    // fixtures (same shape as MonitorEngineTest, kept independent)
    // ------------------------------------------------------------------

    interface Responder {
        HttpModels.HttpResponse respond(SendHttpRequestUseCase.SendCommand cmd);
    }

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
    }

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

    @SuppressWarnings("unchecked")
    private static Map<String, Object> view(MonitorEngine engine, String id) {
        return engine.get(id);
    }

    private static boolean running(MonitorEngine engine, String id) {
        Object v = view(engine, id).get("running");
        return Boolean.TRUE.equals(v);
    }

    private static String state(MonitorEngine engine, String id) {
        return String.valueOf(view(engine, id).get("state"));
    }

    private static int historyCount(MonitorEngine engine, String id) {
        Object n = view(engine, id).get("historyCount");
        return n instanceof Number num ? num.intValue() : -1;
    }

    private static long countFired(FakeSend send, String suffix) {
        synchronized (send.commands) {
            return send.commands.stream()
                    .filter(c -> c.url() != null && c.url().endsWith(suffix))
                    .count();
        }
    }

    private static boolean fired(FakeSend send, String suffix) {
        return countFired(send, suffix) > 0;
    }

    private static void await(BooleanSupplier condition, String message) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (!condition.getAsBoolean() && System.nanoTime() < deadline) {
            Thread.sleep(20);
        }
        assertTrue(condition.getAsBoolean(), message);
    }

    // ------------------------------------------------------------------
    // D1 — a task queued behind a blocking monitor must not fire after the
    // monitor is paused while it waits in the queue.
    // ------------------------------------------------------------------

    @Test
    void pauseWhileRunQueuedMustNotFireOrphanRequest() throws Exception {
        CountDownLatch holdB = new CountDownLatch(1);
        FakeSend send = new FakeSend();
        send.responder = cmd -> {
            if (cmd.url().endsWith("/blockB")) {
                try {
                    holdB.await(5, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            return FakeSend.resp(200, "{}", 5);
        };
        MonitorEngine engine = engine(new FakeStore(), send, 1); // single worker → M must queue
        engine.start();
        try {
            String b = String.valueOf(engine.create(manual("http://fake/blockB")).get("id"));
            String m = String.valueOf(engine.create(manual("http://fake/paused-q")).get("id"));
            engine.tick(); // deterministically submit: B takes the only worker, M queues
            await(() -> fired(send, "/blockB"), "blocking monitor B started");
            // M's task is queued (the lone worker is parked on B) — pause it now.
            engine.pause(m);
            holdB.countDown(); // release B → the worker picks up M's queued task
            await(() -> !running(engine, m), "queued task for M was processed");
            assertFalse(fired(send, "/paused-q"),
                    "a paused monitor's queued task must NOT fire an orphan request");
            assertEquals("PAUSED", state(engine, m));
            assertEquals(0, historyCount(engine, m), "no run may be recorded for a paused monitor");
            // resuming brings it back and it runs fresh against the (unchanged) url
            engine.resume(m);
            await(() -> fired(send, "/paused-q"), "monitor runs again after resume");
            await(() -> historyCount(engine, m) >= 1, "history recorded after resume");
        } finally {
            holdB.countDown();
            engine.close();
        }
    }

    // ------------------------------------------------------------------
    // D1 — same, but the mutation is a URL change while queued: the stale task
    // must not burn a request with the new config. The scheduler is frozen with
    // a pause so the assertion is deterministic (no race with the next tick).
    // ------------------------------------------------------------------

    @Test
    void updateWhileRunQueuedMustNotWasteRequestWithNewConfig() throws Exception {
        CountDownLatch holdB = new CountDownLatch(1);
        FakeSend send = new FakeSend();
        send.responder = cmd -> {
            if (cmd.url().endsWith("/blockB")) {
                try {
                    holdB.await(5, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            return FakeSend.resp(200, "{}", 5);
        };
        MonitorEngine engine = engine(new FakeStore(), send, 1);
        engine.start();
        try {
            String b = String.valueOf(engine.create(manual("http://fake/blockB")).get("id"));
            String m = String.valueOf(engine.create(manual("http://fake/old-q")).get("id"));
            engine.tick();
            await(() -> fired(send, "/blockB"), "blocking monitor B started");
            engine.update(m, new ManageMonitorsUseCase.MonitorInput("novo", null,
                    Map.of("method", "GET", "url", "http://fake/new-q"),
                    60, null, null, null, null, null, null));
            engine.pause(m); // freeze the scheduler so the next assertion is deterministic
            holdB.countDown();
            await(() -> !running(engine, m), "queued task for M was processed");
            assertFalse(fired(send, "/new-q"),
                    "the stale queued task must not fire a wasted request with the new config");
            assertEquals("novo", view(engine, m).get("name"), "update applied to the config");
            engine.resume(m);
            await(() -> fired(send, "/new-q"), "after resume the new config is used");
            await(() -> historyCount(engine, m) >= 1, "history recorded with the new config");
        } finally {
            holdB.countDown();
            engine.close();
        }
    }

    // ------------------------------------------------------------------
    // Scenario integration: the monitor of interest is held mid-run while the
    // pool is saturated by background monitors; the user then changes the URL,
    // fires a manual run (rejected), pauses, resumes and deletes it.
    // ------------------------------------------------------------------

    @Test
    void scenarioMidRunMutationUnderSaturationKeepsStateConsistent() throws Exception {
        CountDownLatch holdM = new CountDownLatch(1);
        CountDownLatch holdBG = new CountDownLatch(1);
        FakeSend send = new FakeSend();
        send.responder = cmd -> {
            String u = cmd.url();
            if (u != null && u.startsWith("http://fake/bg")) {
                try {
                    holdBG.await(8, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            } else if (u != null && u.startsWith("http://fake/scenario")) {
                try {
                    holdM.await(8, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            return FakeSend.resp(200, "{}", 5);
        };
        FakeStore store = new FakeStore();
        MonitorEngine engine = engine(store, send, 3); // M takes one worker; two park on background
        engine.start();
        try {
            // M first so it gets a worker and is held mid-run; background monitors saturate the rest.
            String m = String.valueOf(engine.create(manual("http://fake/scenario-old")).get("id"));
            List<String> bg = new ArrayList<>();
            for (int i = 0; i < 30; i++) {
                bg.add(String.valueOf(engine.create(manual("http://fake/bg" + i)).get("id")));
            }
            engine.tick();
            await(() -> fired(send, "/scenario-old"), "M is in flight (held mid-run)");

            // The review sequence, all while M's run is in flight:
            engine.update(m, new ManageMonitorsUseCase.MonitorInput("mudou", null,
                    Map.of("method", "GET", "url", "http://fake/scenario-new"),
                    60, null, null, null, null, null, null));
            assertThrows(IllegalStateException.class, () -> engine.runNow(m),
                    "manual run must be rejected while the monitor is running (no duplicate)");
            engine.pause(m);
            engine.resume(m);
            engine.delete(m);

            assertThrows(MonitorNotFoundException.class, () -> engine.get(m), "deleted monitor is gone");
            holdM.countDown(); // the held run finishes → its result must be discarded (monitor deleted)
            await(() -> historyCount(engine, bg.get(0)) >= 1 || fired(send, "/bg0"),
                    "pool keeps making progress on other monitors");

            // The held run fired the OLD url exactly once; the new url was never used
            // (the update landed mid-flight and the monitor was deleted before any new run).
            assertEquals(1, countFired(send, "/scenario-old"), "old url fired exactly once");
            assertEquals(0, countFired(send, "/scenario-new"), "new url never fired");
            assertTrue(send.cancelled.stream().anyMatch(r -> r.startsWith("mon_")),
                    "pause/delete must cancel the in-flight request");
            assertTrue(store.loadMonitors().stream().noneMatch(doc -> m.equals(doc.get("id"))),
                    "store must not keep the deleted monitor");

            holdBG.countDown(); // let the saturated background monitors drain
            await(() -> historyCount(engine, bg.get(0)) >= 1, "background monitor committed a run");
            assertEquals("HEALTHY", state(engine, bg.get(0)));
        } finally {
            holdM.countDown();
            holdBG.countDown();
            engine.close();
        }
    }

    // ------------------------------------------------------------------
    // No-overlap invariant under rapid manual triggers (regression guard for
    // the reservation bookkeeping the fix touches).
    // ------------------------------------------------------------------

    @Test
    void rapidManualRunsNeverOverlapAndReleaseTheSlot() throws Exception {
        FakeSend send = new FakeSend(); // instant responder — ordering comes from await, not sleeps
        MonitorEngine engine = engine(new FakeStore(), send, 2);
        engine.start();
        try {
            String m = String.valueOf(engine.create(manual("http://fake/hammer")).get("id"));
            // let the scheduler's first due run land so M is no longer "due" during the hammer
            // (interval 60 → nextRunAt = lastRun + 60s, out of the hammer window).
            await(() -> historyCount(engine, m) >= 1, "first scheduled run");
            for (int i = 0; i < 12; i++) {
                engine.runNow(m);
                await(() -> !running(engine, m), "run " + i + " releases the slot");
            }
            assertEquals(1, send.maxInFlight.get(), "the same monitor must never overlap itself");
            assertFalse(running(engine, m), "the slot is free after the hammer");
            assertEquals("HEALTHY", state(engine, m));
        } finally {
            engine.close();
        }
    }
}