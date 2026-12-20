package ponto.tools.http.domain;

import org.junit.jupiter.api.Test;
import ponto.tools.http.domain.MonitorModels.MonitorState;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class MonitorRulesTest {

    // —— state transitions ——

    @Test
    void pendingBecomesHealthyOnFirstOkRun() {
        assertEquals(MonitorState.HEALTHY,
                MonitorRules.afterRun(MonitorState.PENDING, true, false, 0, 3));
    }

    @Test
    void okButSlowIsDegraded() {
        assertEquals(MonitorState.DEGRADED,
                MonitorRules.afterRun(MonitorState.HEALTHY, true, true, 0, 3));
    }

    @Test
    void failuresBelowThresholdKeepPreviousState() {
        assertEquals(MonitorState.PENDING,
                MonitorRules.afterRun(MonitorState.PENDING, false, false, 1, 3));
        assertEquals(MonitorState.HEALTHY,
                MonitorRules.afterRun(MonitorState.HEALTHY, false, false, 2, 3));
    }

    @Test
    void reachesDownExactlyAtThreshold() {
        assertEquals(MonitorState.HEALTHY,
                MonitorRules.afterRun(MonitorState.HEALTHY, false, false, 2, 3));
        assertEquals(MonitorState.DOWN,
                MonitorRules.afterRun(MonitorState.HEALTHY, false, false, 3, 3));
    }

    @Test
    void recoveryFromDownGoesHealthy() {
        assertEquals(MonitorState.HEALTHY,
                MonitorRules.afterRun(MonitorState.DOWN, true, false, 0, 3));
    }

    @Test
    void pausedNeverTransitions() {
        assertEquals(MonitorState.PAUSED,
                MonitorRules.afterRun(MonitorState.PAUSED, true, false, 0, 3));
        assertEquals(MonitorState.PAUSED,
                MonitorRules.afterRun(MonitorState.PAUSED, false, false, 9, 3));
    }

    // —— JSON validation ——

    @Test
    void blankPathDisablesValidation() {
        assertTrue(MonitorRules.jsonMatches(null, "", "anything"));
        assertTrue(MonitorRules.jsonMatches(null, null, null));
    }

    @Test
    void jsonPathMustExistAndMatch() {
        Object root = java.util.Map.of("status", "ok", "data", java.util.Map.of("count", 7));
        assertTrue(MonitorRules.jsonMatches(root, "status", "ok"));
        assertTrue(MonitorRules.jsonMatches(root, "status", null)); // only existence
        assertFalse(MonitorRules.jsonMatches(root, "status", "fail"));
        assertFalse(MonitorRules.jsonMatches(root, "missing", null));
        assertTrue(MonitorRules.jsonMatches(root, "data.count", "7"));
        assertFalse(MonitorRules.jsonMatches(root, "data.count", "8"));
    }

    // —— stats ——

    @Test
    void emptyWindowYieldsEmptyStats() {
        MonitorModels.MonitorStats s = MonitorRules.stats(List.of(), 1000, 1000);
        assertNull(s.availabilityPct());
        assertNull(s.avgMs());
        assertNull(s.p95Ms());
        assertEquals(0, s.total());
    }

    @Test
    void availabilityAvgAndP95() {
        long now = 100_000;
        List<MonitorModels.MonitorRun> runs = new ArrayList<>();
        // 4 ok runs of 10..40 ms + 1 failed run of 50 ms → 80% availability
        runs.add(run(now - 1000, 10, true));
        runs.add(run(now - 900, 20, true));
        runs.add(run(now - 800, 30, true));
        runs.add(run(now - 700, 40, true));
        runs.add(run(now - 600, 50, false));
        MonitorModels.MonitorStats s = MonitorRules.stats(runs, now, 60_000);
        assertEquals(5, s.total());
        assertEquals(4, s.okCount());
        assertEquals(80.0, s.availabilityPct());
        assertEquals(30.0, s.avgMs()); // (10+20+30+40+50)/5
        assertEquals(50L, s.p95Ms());  // ceil(0.95*5)-1 = index 4 → 50
    }

    @Test
    void runsOutsideWindowAreIgnored() {
        long now = 100_000;
        List<MonitorModels.MonitorRun> runs = List.of(
                run(now - 120_000, 999, false), // older than the 60s window
                run(now - 1000, 10, true));
        MonitorModels.MonitorStats s = MonitorRules.stats(runs, now, 60_000);
        assertEquals(1, s.total());
        assertEquals(100.0, s.availabilityPct());
    }

    @Test
    void singleRunP95IsItself() {
        MonitorModels.MonitorStats s = MonitorRules.stats(
                List.of(run(1000, 42, true)), 1000, 60_000);
        assertEquals(42L, s.p95Ms());
    }

    private static MonitorModels.MonitorRun run(long at, long elapsed, boolean ok) {
        return new MonitorModels.MonitorRun(at, ok ? 200 : 500, elapsed, ok, false,
                ok ? "skip" : "error", ok ? null : "boom");
    }
}
