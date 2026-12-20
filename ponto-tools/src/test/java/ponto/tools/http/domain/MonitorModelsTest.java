package ponto.tools.http.domain;

import org.junit.jupiter.api.Test;
import ponto.tools.http.domain.MonitorModels.MonitorRun;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class MonitorModelsTest {

    private static MonitorRun run(long ts, boolean ok, long elapsedMs, String error) {
        return new MonitorRun(ts, ok ? 200 : 500, elapsedMs, ok, null, null, error, 0, null);
    }

    @Test
    void sanitizeRedactsBearerTokens() {
        String out = MonitorModels.sanitize("Authorization: Bearer abc123def456ghi789");
        assertFalse(out.contains("abc123def456ghi789"), "token must not survive: " + out);
    }

    @Test
    void sanitizeRedactsPasswordsAndSecrets() {
        String out = MonitorModels.sanitize("login failed: password=hunter2 secret=supersecret token=tok123");
        assertFalse(out.contains("hunter2"), out);
        assertFalse(out.contains("supersecret"), out);
        assertFalse(out.contains("tok123"), out);
    }

    @Test
    void sanitizeRedactsUrlCredentials() {
        String out = MonitorModels.sanitize("GET http://user:p4ssw0rd@example.com/v1 falhou");
        assertFalse(out.contains("p4ssw0rd"), out);
        assertTrue(out.contains("example.com"), out);
    }

    @Test
    void sanitizeTruncatesAndHandlesNull() {
        assertEquals("", MonitorModels.sanitize(null));
        assertEquals("", MonitorModels.sanitize("   "));
        String longText = "x".repeat(1000);
        assertTrue(MonitorModels.sanitize(longText).length() <= 501, "truncated: " + MonitorModels.sanitize(longText).length());
    }

    @Test
    void availabilityComputesOkOverTotal() {
        long now = System.currentTimeMillis();
        List<MonitorRun> runs = new ArrayList<>();
        runs.add(run(now - 10_000, true, 100, null));
        runs.add(run(now - 20_000, true, 100, null));
        runs.add(run(now - 30_000, false, 100, "err"));
        runs.add(run(now - 48 * 60 * 60 * 1000L, true, 100, null)); // outside 24h window
        double a = MonitorModels.availability(runs, now - 24 * 60 * 60 * 1000L);
        assertEquals(66.67, a, 0.01);
    }

    @Test
    void availabilityEmptyReturns100() {
        assertEquals(100.0, MonitorModels.availability(List.of(), 0L));
    }

    @Test
    void p95NearestRank() {
        List<Long> values = new ArrayList<>();
        for (int i = 1; i <= 100; i++) values.add((long) i * 10); // 10..1000
        // nearest-rank: ceil(0.95 * 100) = 95 → 950
        assertEquals(950.0, MonitorModels.percentile(values, 0.95), 0.001);
        assertEquals(0.0, MonitorModels.percentile(List.of(), 0.95));
    }

    @Test
    void incidentsContiguousFailuresAreOneIncident() {
        long t0 = 1_000_000L;
        List<MonitorRun> runs = List.of(
                run(t0, false, 10, "a"),
                run(t0 + 5_000, false, 10, "a"),
                run(t0 + 10_000, false, 10, "a"));
        List<MonitorModels.Incident> incidents = MonitorModels.incidents(runs, 5_000);
        assertEquals(1, incidents.size());
        assertEquals(3, incidents.get(0).count());
    }

    @Test
    void incidentsSplitOnGapOrRecovery() {
        long t0 = 1_000_000L;
        List<MonitorRun> runs = List.of(
                run(t0, false, 10, "a"),
                run(t0 + 120_000, false, 10, "a"),   // gap > threshold → new incident
                run(t0 + 240_000, true, 10, null),   // recovery
                run(t0 + 250_000, false, 10, "b"));  // new incident after recovery
        List<MonitorModels.Incident> incidents = MonitorModels.incidents(runs, 5_000);
        assertEquals(3, incidents.size());
        // most recent first
        assertEquals(t0 + 250_000, incidents.get(0).startTs());
        assertEquals(t0 + 120_000, incidents.get(1).startTs());
        assertEquals(t0, incidents.get(2).startTs());
    }

    @Test
    void incidentsAreMostRecentFirst() {
        long t0 = 1_000_000L;
        List<MonitorRun> runs = List.of(
                run(t0, false, 10, "first"),
                run(t0 + 10_000, false, 10, "first"),
                run(t0 + 500_000, false, 10, "second"));
        List<MonitorModels.Incident> incidents = MonitorModels.incidents(runs, 5_000);
        assertEquals("second", incidents.get(0).lastError());
        assertEquals("first", incidents.get(1).lastError());
    }
}
