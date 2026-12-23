package ponto.adapter.out.persistence;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import ponto.TestDb;
import ponto.domain.model.monitor.*;
import java.nio.file.Path;
import java.time.Instant;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;

class MonitorStoreRaceTest {
    @TempDir Path dir;

    @Test void recordRunVersusPauseNeverLeavesOrphanHistory() throws Exception {
        String url = TestDb.freshUrl();
        try (Db db = Db.open(dir, url)) {
            int company = db.company();
            var store = new MonitorStore(db);
            for (int i = 0; i < 100; i++) {
                var m = store.create(company, MonitorConfig.of("m", "r1", "", 5, 30, 200, 0, 2, "", ""));
                var run = new MonitorRun(0, m.id(), Instant.now(), 200, 1, true, true, true, "");
                CountDownLatch go = new CountDownLatch(1);
                ExecutorService ex = Executors.newFixedThreadPool(2);
                Future<Boolean> rec = ex.submit(() -> { go.await(); return store.recordRun(run, MonitorStatus.HEALTHY, 0, m.generation()); });
                Future<?> pau = ex.submit(() -> { go.await(); store.setPaused(company, m.id(), true); return null; });
                go.countDown();
                boolean recorded = rec.get(10, TimeUnit.SECONDS);
                pau.get(10, TimeUnit.SECONDS);
                ex.shutdownNow();
                var hist = store.history(company, m.id(), Instant.now().minusSeconds(3600), 10);
                if (!recorded) assertTrue(hist.isEmpty(), "recordRun returned false but history was written (iteration " + i + ")");
                else assertEquals(1, hist.size(), "recordRun returned true but history missing (iteration " + i + ")");
                store.delete(company, m.id());
            }
        }
    }
}
