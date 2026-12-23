package ponto.bootstrap;

import org.junit.jupiter.api.Test;
import ponto.adapter.out.monitor.MonitorExecutionService;
import ponto.adapter.out.monitor.MonitorScheduler;
import ponto.application.port.out.*;
import ponto.domain.exception.Conflict;
import ponto.domain.model.monitor.*;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;

class MonitorWiringTest {
    static final class Repo implements MonitorRepository {
        public Monitor create(int c, MonitorConfig cfg) { throw new UnsupportedOperationException(); }
        public Monitor update(int c, long id, MonitorConfig cfg) { throw new UnsupportedOperationException(); }
        public void delete(int c, long id) {}
        public Monitor setPaused(int c, long id, boolean p) { throw new UnsupportedOperationException(); }
        public Optional<Monitor> find(int c, long id) { return Optional.empty(); }
        public List<Monitor> list(int c) { return List.of(); }
        public List<Monitor> listAll() { return List.of(); }
        public boolean recordRun(MonitorRun run, MonitorStatus s, int f, long gen) { return false; }
        public List<MonitorRun> history(int c, long id, Instant since, int limit) { return List.of(); }
        public void prune(Instant before) {}
    }

    @Test void concurrentStartCreatesSingleScheduler() throws Exception {
        Repo repo = new Repo();
        MonitorWiring.Runtime rt = new MonitorWiring.Runtime();
        AtomicInteger created = new AtomicInteger();
        MonitorWiring w = new MonitorWiring(repo, rt, () -> 1, (r, svc) -> {
            created.incrementAndGet();
            return new MonitorScheduler(r, new MonitorExecutionService(r, cid -> Map.of("items", List.of()),
                (req, to) -> new MonitorHttpPort.Result(200, "", 1, null)), 1, 1);
        });
        int n = 8;
        ExecutorService pool = Executors.newFixedThreadPool(n);
        CountDownLatch go = new CountDownLatch(1);
        List<Future<?>> fs = new ArrayList<>();
        for (int i = 0; i < n; i++) fs.add(pool.submit(() -> { go.await(); w.start(cid -> Map.of("items", List.of())); return null; }));
        go.countDown();
        for (Future<?> f : fs) f.get(10, TimeUnit.SECONDS);
        assertEquals(1, created.get(), "concurrent start() must create exactly one scheduler");
        assertNotNull(rt.scheduler);
        w.stop();
        assertNull(rt.scheduler);
        assertNull(rt.http);
        w.stop();
        w.start(cid -> Map.of("items", List.of()));
        assertEquals(2, created.get(), "restart after stop must create a new scheduler");
        w.stop();
        pool.shutdownNow();
    }

    @Test void runWithoutSchedulerReportsInactive() {
        MonitorWiring w = new MonitorWiring(new Repo(), new MonitorWiring.Runtime(), () -> 1);
        Conflict c = assertThrows(Conflict.class, () -> w.runMonitor().execute(1));
        assertTrue(c.getMessage().contains("agendados"));
    }
}