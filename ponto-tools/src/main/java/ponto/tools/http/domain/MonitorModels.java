package ponto.tools.http.domain;

import java.util.ArrayList;
import java.util.List;

/**
 * Pure domain DTOs for HTTP endpoint monitoring. No frameworks, no adapters.
 *
 * A monitor turns an existing collection item into an availability watcher.
 * States:
 *   PENDING  — created, never ran (or never completed)
 *   HEALTHY  — zero consecutive failures
 *   DEGRADED — some consecutive failures, below the failure threshold
 *   DOWN     — consecutive failures reached the threshold
 *   PAUSED   — manually paused (history is kept; nothing runs)
 *
 * An execution is "ok" when the HTTP status equals the expected status, the
 * elapsed time is below the max acceptable response time (when set) and the
 * optional JSON field validation passes (when enabled).
 */
public final class MonitorModels {
    private MonitorModels() { }

    public enum MonitorState { PENDING, HEALTHY, DEGRADED, DOWN, PAUSED }

    /** Sanitization of an error message before it is persisted or shown. */
    public static String sanitize(String text) {
        if (text == null || text.isBlank()) return "";
        String out = text;
        // Authorization/token/password style fragments
        out = out.replaceAll("(?i)(bearer\\s+)[A-Za-z0-9._\\-]+", "$1***");
        out = out.replaceAll("(?i)(authorization\\s*[:=]\\s*)[^\\s,;]+", "$1***");
        out = out.replaceAll("(?i)(password|passwd|secret|token|api[-_]?key|access[-_]?key|session[-_]?token)(\\s*[:=]\\s*)([^\\s,;]+)",
                "$1$2***");
        // URLs with credentials: scheme://user:pass@host
        out = out.replaceAll("(?i)([a-z][a-z0-9+.-]*://)[^\\s/@]+@", "$1***@");
        if (out.length() > 500) out = out.substring(0, 500) + "…";
        return out.trim();
    }

    /** Configurable retention: maximum history entries kept per monitor. */
    public static final int DEFAULT_HISTORY_LIMIT = 500;
    public static final int MAX_HISTORY_LIMIT = 5000;
    public static final int MIN_INTERVAL_SECONDS = 5;
    public static final int MAX_INTERVAL_SECONDS = 86400;
    public static final int MAX_CONCURRENT_LIMIT = 10;
    public static final int DEFAULT_MAX_CONCURRENT = 3;
    public static final int MAX_TIMEOUT_SECONDS = 300;

    public record MonitorConfig(
            String id,
            String name,
            String itemId,
            String environmentId,
            int intervalSeconds,
            int timeoutSeconds,
            int expectedStatus,
            long maxResponseMs,
            int failureThreshold,
            String jsonPath,
            String jsonEquals,
            boolean validationEnabled,
            MonitorState state,
            int consecutiveFailures,
            long nextRunAt,
            long createdAt,
            long updatedAt,
            long lastRunAt
    ) {
        public MonitorConfig withState(MonitorState s, int failures, long nextRunAt, long lastRunAt, long updatedAt) {
            return new MonitorConfig(id, name, itemId, environmentId, intervalSeconds, timeoutSeconds,
                    expectedStatus, maxResponseMs, failureThreshold, jsonPath, jsonEquals,
                    validationEnabled, s, failures, nextRunAt, createdAt, updatedAt, lastRunAt);
        }

        public MonitorConfig withConfig(String name, String itemId, String environmentId,
                                        int intervalSeconds, int timeoutSeconds, int expectedStatus,
                                        long maxResponseMs, int failureThreshold,
                                        String jsonPath, String jsonEquals, boolean validationEnabled,
                                        long updatedAt) {
            return new MonitorConfig(id, name, itemId, environmentId, intervalSeconds, timeoutSeconds,
                    expectedStatus, maxResponseMs, failureThreshold, jsonPath, jsonEquals,
                    validationEnabled, state, consecutiveFailures, nextRunAt, createdAt, updatedAt, lastRunAt);
        }
    }

    /** One completed execution. Never contains headers, bodies or tokens. */
    public record MonitorRun(
            long ts,
            int status,
            long elapsedMs,
            boolean ok,
            Boolean validationOk,
            String validationDetail,
            String error,
            int consecutiveFailuresAfter,
            MonitorState stateAfter
    ) { }

    /** Computed view of a monitor: config + recent metrics. */
    public record MonitorView(
            MonitorConfig config,
            int totalRuns,
            int okRuns,
            double availability24h,
            double avgLatency24h,
            double p95Latency24h,
            long lastRunAt,
            long nextRunAt,
            boolean running,
            List<MonitorRun> recentRuns
    ) { }

    /** Rolling 24h availability: ok runs / total runs. 100 when there are no runs. */
    public static double availability(List<MonitorRun> runs, long sinceTs) {
        int total = 0;
        int ok = 0;
        for (MonitorRun r : runs) {
            if (r.ts() < sinceTs) continue;
            total++;
            if (r.ok()) ok++;
        }
        if (total == 0) return 100.0;
        return Math.round(ok * 10000.0 / total) / 100.0;
    }

    /** Average elapsed time over the given runs (0 when empty). */
    public static double avgLatency(List<MonitorRun> runs, long sinceTs) {
        long sum = 0;
        int n = 0;
        for (MonitorRun r : runs) {
            if (r.ts() < sinceTs) continue;
            sum += r.elapsedMs();
            n++;
        }
        return n == 0 ? 0.0 : (double) sum / n;
    }

    /** Nearest-rank percentile over the given runs (0 when empty). */
    public static double p95(List<MonitorRun> runs, long sinceTs) {
        List<Long> lat = new ArrayList<>();
        for (MonitorRun r : runs) {
            if (r.ts() < sinceTs) continue;
            lat.add(r.elapsedMs());
        }
        return percentile(lat, 0.95);
    }

    public static double percentile(List<Long> values, double p) {
        if (values == null || values.isEmpty()) return 0.0;
        List<Long> sorted = new ArrayList<>(values);
        sorted.sort(Long::compareTo);
        int idx = (int) Math.ceil(p * sorted.size()) - 1;
        if (idx < 0) idx = 0;
        if (idx >= sorted.size()) idx = sorted.size() - 1;
        return sorted.get(idx).doubleValue();
    }

    /** Incident: a contiguous run of failed executions (gap > 2x interval = new incident). */
    public record Incident(long startTs, long endTs, int count, String lastError, String lastStatus) { }

    public static List<Incident> incidents(List<MonitorRun> runs, long intervalMs) {
        List<MonitorRun> sorted = new ArrayList<>(runs);
        sorted.sort((a, b) -> Long.compare(a.ts(), b.ts()));
        List<Incident> out = new ArrayList<>();
        Incident current = null;
        for (MonitorRun r : sorted) {
            if (r.ok()) {
                if (current != null) { out.add(current); current = null; }
                continue;
            }
            long gapMs = current == null ? 0 : r.ts() - current.endTs();
            if (current != null && gapMs <= Math.max(intervalMs * 2, 60_000)) {
                current = new Incident(current.startTs(), r.ts(), current.count() + 1, r.error(), r.status() == 0 ? "error" : String.valueOf(r.status()));
            } else {
                if (current != null) out.add(current);
                current = new Incident(r.ts(), r.ts(), 1, r.error(), r.status() == 0 ? "error" : String.valueOf(r.status()));
            }
        }
        if (current != null) out.add(current);
        // Most recent first.
        List<Incident> reversed = new ArrayList<>(out);
        java.util.Collections.reverse(reversed);
        return reversed;
    }
}
