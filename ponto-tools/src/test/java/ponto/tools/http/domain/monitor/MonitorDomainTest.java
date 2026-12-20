package ponto.tools.http.domain.monitor;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class MonitorDomainTest {

    private static MonitorDomain.MonitorRun run(long secondsAgo, MonitorDomain.Outcome o, long ms) {
        return new MonitorDomain.MonitorRun("r", Instant.EPOCH.plusSeconds(3600).minusSeconds(secondsAgo),
                o == MonitorDomain.Outcome.FAILURE ? 500 : 200, ms, o, null, o == MonitorDomain.Outcome.FAILURE ? "boom" : null);
    }

    @Test void stateTransitionsPendingToHealthyToDegradedToDownAndRecovery() {
        var st = MonitorDomain.MonitorState.pending();
        assertEquals(MonitorDomain.Health.PENDING, st.health());
        st = st.after(MonitorDomain.Outcome.SUCCESS, 2, Instant.EPOCH);
        assertEquals(MonitorDomain.Health.HEALTHY, st.health());
        st = st.after(MonitorDomain.Outcome.DEGRADED, 2, Instant.EPOCH.plusSeconds(60));
        assertEquals(MonitorDomain.Health.DEGRADED, st.health());
        st = st.after(MonitorDomain.Outcome.FAILURE, 2, Instant.EPOCH.plusSeconds(120));
        assertEquals(MonitorDomain.Health.DEGRADED, st.health());
        assertEquals(1, st.consecutiveFailures());
        st = st.after(MonitorDomain.Outcome.FAILURE, 2, Instant.EPOCH.plusSeconds(180));
        assertEquals(MonitorDomain.Health.DOWN, st.health());
        assertEquals(2, st.consecutiveFailures());
        st = st.after(MonitorDomain.Outcome.SUCCESS, 2, Instant.EPOCH.plusSeconds(240));
        assertEquals(MonitorDomain.Health.HEALTHY, st.health());
        assertEquals(0, st.consecutiveFailures());
    }

    @Test void availabilityAndP95Over24h() {
        Instant now = Instant.EPOCH.plusSeconds(3600);
        List<MonitorDomain.MonitorRun> runs = List.of(
                run(10, MonitorDomain.Outcome.SUCCESS, 100),
                run(20, MonitorDomain.Outcome.SUCCESS, 200),
                run(30, MonitorDomain.Outcome.FAILURE, 300),
                run(90000, MonitorDomain.Outcome.FAILURE, 999)); // outside 24h
        MonitorDomain.MonitorStats stats = MonitorDomain.MonitorStats.compute(runs, now);
        assertEquals(2.0 / 3.0, stats.availability24h(), 1e-9);
        assertEquals(200.0, stats.averageMs(), 1e-9);
        assertEquals(300.0, stats.p95Ms(), 1e-9); // nearest-rank on [100,200,300]
        assertEquals(1, stats.incidents().size());
    }

    @Test void noHistoryYieldsNullStatsNotZero() {
        MonitorDomain.MonitorStats stats = MonitorDomain.MonitorStats.compute(List.of(), Instant.EPOCH);
        assertNull(stats.availability24h());
        assertNull(stats.averageMs());
        assertNull(stats.p95Ms());
        assertTrue(stats.incidents().isEmpty());
    }

    @Test void sanitizeRemovesTokensAndSecrets() {
        String out = MonitorDomain.sanitizeError(
                "401 Bearer topsecret123 password=hunter2 Authorization: Bearer abc Cookie: session=xyz", List.of());
        assertFalse(out.contains("topsecret123"));
        assertFalse(out.contains("hunter2"));
        assertFalse(out.contains("session=xyz"));
        assertTrue(out.contains("********"));
        assertEquals("key=********", MonitorDomain.sanitizeError("key=supersecretvalue", List.of("supersecretvalue")));
    }

    @Test void configValidationRejectsBadRanges() {
        assertThrows(IllegalArgumentException.class, () -> new MonitorDomain.MonitorConfig(
                "m", "n", "r1", 2, 30, Set.of(200), 5000, 3, null, null, null, true));
        assertThrows(IllegalArgumentException.class, () -> new MonitorDomain.MonitorConfig(
                "m", "n", "r1", 60, 30, Set.of(), 5000, 3, null, null, null, true));
        assertThrows(IllegalArgumentException.class, () -> new MonitorDomain.MonitorConfig(
                "m", "n", "r1", 60, 30, Set.of(200), 5000, 3, "data.status", null, null, true));
    }
}
