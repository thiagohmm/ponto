package ponto.tools.http.domain;

import java.util.ArrayList;
import java.util.List;

/**
 * Pure rules for monitor state transitions and history statistics. No I/O, no
 * framework: everything is testable in isolation (requirement: state
 * transitions, consecutive failures, recovery, availability and P95).
 */
public final class MonitorRules {
    private MonitorRules() { }

    /**
     * State after a run completes.
     *
     * <ul>
     *   <li>ok run → HEALTHY, or DEGRADED when it exceeded maxResponseMs.</li>
     *   <li>failed run → DOWN once {@code consecutiveFailures} reaches
     *       {@code threshold}; below the threshold the previous state is kept
     *       (PENDING stays PENDING until there is a conclusive result).</li>
     * </ul>
     *
     * PAUSED never transitions here: paused monitors do not run.
     */
    public static MonitorModels.MonitorState afterRun(MonitorModels.MonitorState current,
                                                      boolean ok, boolean slow,
                                                      int consecutiveFailures, int threshold) {
        if (current == MonitorModels.MonitorState.PAUSED) return MonitorModels.MonitorState.PAUSED;
        if (ok) {
            return slow ? MonitorModels.MonitorState.DEGRADED : MonitorModels.MonitorState.HEALTHY;
        }
        if (threshold > 0 && consecutiveFailures >= threshold) {
            return MonitorModels.MonitorState.DOWN;
        }
        return current;
    }

    /**
     * Optional JSON field validation. {@code path} blank disables validation.
     * When {@code expect} is blank the field only has to exist; otherwise the
     * string form of the value must match exactly.
     */
    public static boolean jsonMatches(Object parsedRoot, String path, String expect) {
        if (path == null || path.isBlank()) return true;
        if (parsedRoot == null) return false;
        Object value = JsonPath.get(parsedRoot, path);
        if (value == null) return false;
        if (expect == null || expect.isBlank()) return true;
        return expect.equals(String.valueOf(value));
    }

    /**
     * Availability and latency over the runs inside {@code windowMs} ending at
     * {@code now}. Older runs are ignored; an empty window yields
     * {@link MonitorModels.MonitorStats#EMPTY} (UI shows "—" until the first
     * run — documented decision).
     */
    public static MonitorModels.MonitorStats stats(List<MonitorModels.MonitorRun> runs, long now, long windowMs) {
        if (runs == null || runs.isEmpty()) return MonitorModels.MonitorStats.EMPTY;
        List<Long> latencies = new ArrayList<>();
        int ok = 0;
        int total = 0;
        long sum = 0;
        long floor = now - windowMs;
        for (MonitorModels.MonitorRun r : runs) {
            if (r.at() < floor) continue;
            total++;
            if (r.ok()) ok++;
            sum += Math.max(0, r.elapsedMs());
            latencies.add(Math.max(0, r.elapsedMs()));
        }
        if (total == 0) return MonitorModels.MonitorStats.EMPTY;
        double availability = Math.round(ok * 1000.0 / total) / 10.0;
        double avg = Math.round(sum * 10.0 / total) / 10.0;
        latencies.sort(Long::compareTo);
        int idx = (int) Math.ceil(0.95 * latencies.size()) - 1;
        if (idx < 0) idx = 0;
        if (idx >= latencies.size()) idx = latencies.size() - 1;
        return new MonitorModels.MonitorStats(availability, avg, latencies.get(idx), total, ok);
    }
}
