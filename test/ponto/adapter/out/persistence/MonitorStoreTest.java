package ponto.adapter.out.persistence;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import ponto.TestDb;
import ponto.domain.model.monitor.*;
import java.nio.file.Path;
import java.time.Instant;
import static org.junit.jupiter.api.Assertions.*;

class MonitorStoreTest {
    @TempDir Path dir;

    @Test void crudRecordRunAndStaleGeneration() {
        String url = TestDb.freshUrl();
        try (Db db = Db.open(dir, url)) {
            int company = db.company();
            var store = new MonitorStore(db);
            var cfg = MonitorConfig.of("api", "r1", "", 60, 30, 200, 0, 2, "", "");
            var m = store.create(company, cfg);
            assertEquals(MonitorStatus.PENDING, m.status());
            assertEquals(1, store.list(company).size());

            var run = new MonitorRun(0, m.id(), Instant.now(), 200, 42, true, true, true, "");
            assertTrue(store.recordRun(run, MonitorStatus.HEALTHY, 0, m.generation()));
            assertEquals(MonitorStatus.HEALTHY, store.find(company, m.id()).orElseThrow().status());
            assertEquals(1, store.history(company, m.id(), Instant.now().minusSeconds(3600), 10).size());

            // Pause bumps the generation: a run started before the pause is stale.
            var paused = store.setPaused(company, m.id(), true);
            assertEquals(MonitorStatus.PAUSED, paused.status());
            assertFalse(store.recordRun(new MonitorRun(0, m.id(), Instant.now(), 500, 1, false, true, true, "x"), MonitorStatus.DOWN, 2, m.generation()));
            assertEquals(1, store.history(company, m.id(), Instant.now().minusSeconds(3600), 10).size());
            var resumed = store.setPaused(company, m.id(), false);
            assertEquals(MonitorStatus.PENDING, resumed.status());
            assertNotEquals(paused.generation(), resumed.generation());

            store.delete(company, m.id());
            assertTrue(store.list(company).isEmpty());
            assertTrue(store.history(company, m.id(), Instant.now().minusSeconds(3600), 10).isEmpty());
        }
    }

    @Test void findByIdAndHistoryBatch() {
        String url = TestDb.freshUrl();
        try (Db db = Db.open(dir, url)) {
            int company = db.company();
            var store = new MonitorStore(db);
            var m1 = store.create(company, MonitorConfig.of("api", "r1", "", 60, 30, 200, 0, 2, "", ""));
            var m2 = store.create(company, MonitorConfig.of("other", "r2", "", 60, 30, 200, 0, 2, "", ""));
            for (int i = 0; i < 3; i++)
                assertTrue(store.recordRun(new MonitorRun(0, m1.id(), Instant.now(), 200, 10 + i, true, true, true, ""), MonitorStatus.HEALTHY, 0, m1.generation()));
            assertTrue(store.recordRun(new MonitorRun(0, m2.id(), Instant.now(), 500, 10, false, true, true, "x"), MonitorStatus.DOWN, 1, m2.generation()));
            assertTrue(store.findById(m1.id()).isPresent());
            assertTrue(store.findById(999_999).isEmpty());
            var batch = store.historyBatch(company, Instant.now().minusSeconds(3600), 2);
            assertEquals(2, batch.get(m1.id()).size(), "the per-monitor limit must cap each monitor's history");
            assertEquals(1, batch.get(m2.id()).size());
            assertEquals(200, batch.get(m1.id()).get(0).httpStatus());
        }
    }
}
