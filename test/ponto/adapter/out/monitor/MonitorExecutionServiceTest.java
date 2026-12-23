package ponto.adapter.out.monitor;

import org.junit.jupiter.api.Test;
import ponto.application.port.out.*;
import ponto.domain.model.monitor.*;
import java.time.Instant;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class MonitorExecutionServiceTest {
    static MonitorConfig cfg(String requestId, String jsonPath, String jsonExpected) {
        return MonitorConfig.of("m", requestId, "", 60, 30, 200, 0, 2, jsonPath, jsonExpected);
    }
    static Monitor monitor(long id, MonitorConfig cfg) {
        return new Monitor(id, 1, cfg, MonitorStatus.PENDING, 0, null, Instant.now(), Instant.now(), 1);
    }
    static MonitorCollectionPort coll(String requestId) {
        return cid -> Map.of("items", List.of(Map.of("id", requestId, "method", "GET", "url", "http://x/")));
    }

    @Test void truncatedBodySkipsValidationButRecordsRun() {
        MonitorRaceTest.FakeRepo repo = new MonitorRaceTest.FakeRepo();
        Monitor m = monitor(1, cfg("r1", "status", "ok"));
        repo.all.put(1L, m);
        MonitorExecutionService svc = new MonitorExecutionService(repo, coll("r1"),
            (req, to) -> new MonitorHttpPort.Result(200, "", 5, null, true));
        svc.run(m);
        assertEquals(1, repo.recorded.size());
        MonitorRun r = repo.recorded.get(0);
        assertTrue(r.ok());
        assertTrue(r.validationSkipped(), "a truncated body cannot satisfy a JSON check");
        assertFalse(r.validationPassed());
        assertEquals(MonitorStatus.HEALTHY, repo.all.get(1L).status());
    }

    @Test void interruptedExecutionRecordsNothing() {
        MonitorRaceTest.FakeRepo repo = new MonitorRaceTest.FakeRepo();
        Monitor m = monitor(1, cfg("r1", "", ""));
        repo.all.put(1L, m);
        MonitorExecutionService svc = new MonitorExecutionService(repo, coll("r1"), (req, to) -> {
            Thread.currentThread().interrupt();
            return new MonitorHttpPort.Result(0, "", 1, null);
        });
        svc.run(m);
        Thread.interrupted();
        assertTrue(repo.recorded.isEmpty(), "an interrupted execution must not be recorded");
        assertEquals(MonitorStatus.PENDING, repo.all.get(1L).status());
    }

    @Test void collectionFailureStillRecords() {
        MonitorRaceTest.FakeRepo repo = new MonitorRaceTest.FakeRepo();
        Monitor m = monitor(1, cfg("r1", "", ""));
        repo.all.put(1L, m);
        MonitorCollectionPort broken = cid -> { throw new IllegalStateException("boom"); };
        MonitorExecutionService svc = new MonitorExecutionService(repo, broken,
            (req, to) -> new MonitorHttpPort.Result(200, "", 1, null));
        svc.run(m);
        assertEquals(1, repo.recorded.size());
        assertFalse(repo.recorded.get(0).ok());
        assertEquals("falha ao carregar collection", repo.recorded.get(0).error());
    }
}