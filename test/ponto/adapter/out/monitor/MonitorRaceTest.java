package ponto.adapter.out.monitor;

import org.junit.jupiter.api.Test;
import ponto.application.port.out.*;
import ponto.domain.model.monitor.*;
import java.lang.reflect.Field;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import static org.junit.jupiter.api.Assertions.*;

class MonitorRaceTest {
    /** Thread-safe fake mirroring MonitorStore semantics (generation + PAUSED guard). */
    static final class FakeRepo implements MonitorRepository {
        final Map<Long, Monitor> all = new ConcurrentHashMap<>();
        final List<MonitorRun> recorded = new CopyOnWriteArrayList<>();
        public synchronized Monitor create(int c, MonitorConfig cfg) {
            Monitor m = new Monitor(1, c, cfg, MonitorStatus.PENDING, 0, null, Instant.now(), Instant.now(), 1);
            all.put(1L, m); return m;
        }
        public synchronized Monitor update(int c, long id, MonitorConfig cfg) {
            Monitor m = all.get(id); Monitor u = new Monitor(id, c, cfg, m.status(), m.consecutiveFailures(),
                m.lastRunAt(), m.createdAt(), Instant.now(), m.generation() + 1);
            all.put(id, u); return u;
        }
        public void delete(int c, long id) { all.remove(id); }
        public synchronized Monitor setPaused(int c, long id, boolean p) {
            Monitor m = all.get(id);
            Monitor u = m.withStatus(p ? MonitorStatus.PAUSED : MonitorStatus.PENDING, m.consecutiveFailures(), m.lastRunAt(), m.generation() + 1);
            all.put(id, u); return u;
        }
        public Optional<Monitor> find(int c, long id) { return Optional.ofNullable(all.get(id)); }
        public List<Monitor> list(int c) { return all.values().stream().filter(m -> m.companyId() == c).toList(); }
        public List<Monitor> listAll() { return List.copyOf(all.values()); }
        public synchronized boolean recordRun(MonitorRun run, MonitorStatus s, int f, long gen) {
            Monitor m = all.get(run.monitorId());
            if (m == null || m.generation() != gen || m.status() == MonitorStatus.PAUSED) return false;
            recorded.add(run);
            all.put(run.monitorId(), m.withStatus(s, f, run.executedAt(), gen));
            return true;
        }
        public List<MonitorRun> history(int c, long id, Instant since, int limit) {
            return recorded.stream().filter(r -> r.monitorId() == id).toList();
        }
        public void prune(Instant before) {}
    }

    static MonitorConfig cfg(String requestId) {
        return MonitorConfig.of("m", requestId, "", 5, 30, 200, 0, 2, "", "");
    }
    static Monitor monitor(long id, String requestId, MonitorStatus st, long gen) {
        return new Monitor(id, 1, cfg(requestId), st, 0, Instant.now().minusSeconds(120), Instant.now(), Instant.now(), gen);
    }
    /** Collection whose items carry distinct URLs per requestId. */
    static MonitorCollectionPort coll() {
        return cid -> Map.of("items", List.of(
            Map.of("id", "r1", "method", "GET", "url", "http://old/"),
            Map.of("id", "r2", "method", "GET", "url", "http://new/")));
    }

    @Test void queuedExecutionUsesFreshConfigAfterEdit() throws Exception {
        FakeRepo repo = new FakeRepo();
        CountDownLatch blockerStarted = new CountDownLatch(1);
        CountDownLatch releaseBlocker = new CountDownLatch(1);
        List<String> urls = new CopyOnWriteArrayList<>();
        MonitorHttpPort http = (req, to) -> {
            urls.add(req.url());
            if (req.url().equals("http://block/")) {
                blockerStarted.countDown();
                try { releaseBlocker.await(); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            }
            return new MonitorHttpPort.Result(200, "", 1, null);
        };
        MonitorExecutionService svc = new MonitorExecutionService(repo, cid -> Map.of("items", List.of(
            Map.of("id", "r0", "method", "GET", "url", "http://block/"),
            Map.of("id", "r1", "method", "GET", "url", "http://old/"),
            Map.of("id", "r2", "method", "GET", "url", "http://new/"))), http);
        MonitorScheduler sch = new MonitorScheduler(repo, svc, 1, 30); // single worker
        repo.all.put(1L, monitor(1, "r0", MonitorStatus.PENDING, 1));
        repo.all.put(2L, monitor(2, "r1", MonitorStatus.PENDING, 1));
        assertTrue(sch.trySubmit(repo.all.get(1L)));
        assertTrue(blockerStarted.await(5, TimeUnit.SECONDS));
        // Target queued behind the blocker; edit its URL before the worker picks it up.
        assertTrue(sch.trySubmit(repo.all.get(2L)));
        repo.update(1, 2, cfg("r2"));
        releaseBlocker.countDown();
        CountDownLatch done = new CountDownLatch(1);
        // Wait deterministically until the queued run has been recorded or discarded.
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (repo.recorded.size() < 2 && System.nanoTime() < deadline) Thread.yield();
        sch.stop();
        assertEquals(List.of("http://block/", "http://new/"), urls,
            "queued execution must re-fetch and use the edited request, not the stale snapshot");
        assertEquals(2, repo.recorded.size());
    }

    @Test void manualRunOnPausedMonitorIsRejected() throws Exception {
        FakeRepo repo = new FakeRepo();
        AtomicInteger calls = new AtomicInteger();
        MonitorExecutionService svc = new MonitorExecutionService(repo, coll(),
            (req, to) -> { calls.incrementAndGet(); return new MonitorHttpPort.Result(200, "", 1, null); });
        repo.all.put(1L, monitor(1, "r1", MonitorStatus.PAUSED, 1));
        var sch = new MonitorScheduler(repo, svc, 1, 30);
        assertFalse(sch.runNow(1), "manual run must not fire for a PAUSED monitor");
        assertEquals(0, calls.get());
        sch.stop();
    }

    @Test void submitAfterWorkerShutdownDoesNotLeakClaim() throws Exception {
        FakeRepo repo = new FakeRepo();
        MonitorExecutionService svc = new MonitorExecutionService(repo, coll(),
            (req, to) -> new MonitorHttpPort.Result(200, "", 1, null));
        var sch = new MonitorScheduler(repo, svc, 1, 30);
        Field f = MonitorScheduler.class.getDeclaredField("workers");
        f.setAccessible(true);
        ((ExecutorService) f.get(sch)).shutdown(); // shutdown races the claim
        repo.all.put(1L, monitor(1, "r1", MonitorStatus.PENDING, 1));
        assertDoesNotThrow(() -> assertFalse(sch.trySubmit(repo.all.get(1L))));
        assertFalse(sch.isRunning(1), "rejected submission must release the per-monitor claim");
    }

    @Test void deleteDuringExecutionDiscardsResult() throws Exception {
        FakeRepo repo = new FakeRepo();
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        MonitorExecutionService svc = new MonitorExecutionService(repo, coll(), (req, to) -> {
            started.countDown(); try { release.await(); } catch (InterruptedException e) { Thread.currentThread().interrupt(); } return new MonitorHttpPort.Result(200, "", 1, null);
        });
        repo.all.put(1L, monitor(1, "r1", MonitorStatus.PENDING, 1));
        var sch = new MonitorScheduler(repo, svc, 1, 30);
        assertTrue(sch.trySubmit(repo.all.get(1L)));
        assertTrue(started.await(5, TimeUnit.SECONDS));
        repo.delete(1, 1);
        release.countDown();
        CountDownLatch finished = new CountDownLatch(1);
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (sch.isRunning(1) && System.nanoTime() < deadline) Thread.yield();
        sch.stop();
        assertTrue(repo.recorded.isEmpty(), "result of a deleted monitor must not be recorded");
        assertFalse(sch.isRunning(1));
    }

    @Test void queuedTaskDoesNotFireAfterStop() throws Exception {
        FakeRepo repo = new FakeRepo();
        CountDownLatch blockA = new CountDownLatch(1);
        CountDownLatch releaseA = new CountDownLatch(1);
        List<String> urls = new CopyOnWriteArrayList<>();
        MonitorHttpPort http = (req, to) -> {
            urls.add(req.url());
            if (req.url().equals("http://block/")) {
                blockA.countDown();
                try { releaseA.await(); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            }
            return new MonitorHttpPort.Result(200, "", 1, null);
        };
        MonitorExecutionService svc = new MonitorExecutionService(repo, cid -> Map.of("items", List.of(
            Map.of("id", "r0", "method", "GET", "url", "http://block/"),
            Map.of("id", "r1", "method", "GET", "url", "http://queued/"))), http);
        MonitorScheduler sch = new MonitorScheduler(repo, svc, 1, 30, 0, 5);
        repo.all.put(1L, monitor(1, "r0", MonitorStatus.PENDING, 1));
        repo.all.put(2L, monitor(2, "r1", MonitorStatus.PENDING, 1));
        assertTrue(sch.trySubmit(repo.all.get(1L)));
        assertTrue(blockA.await(5, TimeUnit.SECONDS));
        assertTrue(sch.trySubmit(repo.all.get(2L)));
        Thread stopper = new Thread(sch::stop);
        stopper.start();
        long stoppedDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (!sch.isStopped() && System.nanoTime() < stoppedDeadline) Thread.yield();
        assertTrue(sch.isStopped());
        releaseA.countDown();
        stopper.join(15000);
        assertFalse(stopper.isAlive());
        assertFalse(urls.contains("http://queued/"), "a task queued behind a running one must not fire after stop() began");
        assertEquals(1, repo.recorded.size());
    }

    @Test void shutdownInterruptDoesNotRecordFailure() throws Exception {
        FakeRepo repo = new FakeRepo();
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch never = new CountDownLatch(1);
        MonitorHttpPort http = (req, to) -> {
            started.countDown();
            try { never.await(); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            return new MonitorHttpPort.Result(0, "", 1, null);
        };
        MonitorExecutionService svc = new MonitorExecutionService(repo, coll(), http);
        repo.all.put(1L, monitor(1, "r1", MonitorStatus.PENDING, 1));
        MonitorScheduler sch = new MonitorScheduler(repo, svc, 1, 30, 0, 0);
        assertTrue(sch.trySubmit(repo.all.get(1L)));
        assertTrue(started.await(5, TimeUnit.SECONDS));
        sch.stop();
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (sch.isRunning(1) && System.nanoTime() < deadline) Thread.yield();
        assertTrue(repo.recorded.isEmpty(), "an execution interrupted by shutdown must not be recorded");
        assertEquals(MonitorStatus.PENDING, repo.all.get(1L).status());
        assertFalse(sch.isRunning(1));
    }
}
