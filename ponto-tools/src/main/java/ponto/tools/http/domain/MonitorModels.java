package ponto.tools.http.domain;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Pure domain DTOs for endpoint availability monitors (Monitores).
 *
 * <p>A monitor wraps an existing HTTP request (snapshot of a collection item,
 * same shape the collection runner consumes) and checks it on an interval.
 * Everything here is framework-free: maps/lists/records only, so the hexagonal
 * fitness function keeps passing.
 */
public final class MonitorModels {
    private MonitorModels() { }

    /** Lifecycle state of a monitor (PAUSED is an explicit state, not a flag). */
    public enum MonitorState {
        PENDING,    // created, no conclusive run yet
        HEALTHY,    // last run ok and within the response-time budget
        DEGRADED,   // last run ok but slower than maxResponseMs
        DOWN,       // failureThreshold consecutive failures
        PAUSED      // scheduler suspended; previous state kept in resumeState
    }

    /**
     * Monitor configuration. {@code request} is a snapshot of a collection item
     * (method, url, headers, body, auth, ssl, vars, secretVars…) taken at
     * create/update time, so the monitor keeps working even if the original
     * request is renamed, moved or deleted.
     */
    public record MonitorConfig(
            String id,
            String name,
            String sourceItemId,
            Map<String, Object> request,
            int intervalSeconds,
            int timeoutSeconds,
            int expectedStatus,
            long maxResponseMs,
            int failureThreshold,
            String jsonPath,
            String jsonExpect,
            long createdAt
    ) { }

    /**
     * One execution result. Deliberately carries no headers, no body and no
     * URL: {@code error} is sanitized by {@link MonitorSanitize} before it
     * reaches the history (requirement: never persist tokens or sensitive
     * headers).
     */
    public record MonitorRun(
            long at,
            Integer status,
            long elapsedMs,
            boolean ok,
            boolean slow,
            String validation,
            String error
    ) { }

    /**
     * A DOWN episode. Opened when a run flips the monitor to DOWN, closed when
     * a later run recovers it. Kept separately from the run history so short
     * incidents survive history pruning.
     */
    public record MonitorIncident(long startedAt, Long endedAt, String reason) { }

    /**
     * Availability/latency summary over a window of runs. Availability is the
     * share of ok runs; avg/p95 are over elapsedMs of every run in the window
     * (failed runs included — a timeout is real latency). Nulls mean "no data
     * in the window" (UI shows an em dash).
     */
    public record MonitorStats(Double availabilityPct, Double avgMs, Long p95Ms, int total, int okCount) {
        public static final MonitorStats EMPTY = new MonitorStats(null, null, null, 0, 0);
    }

    /**
     * Mutable per-monitor runtime held by the engine: current state, failure
     * streak, schedule anchors and the bounded history/incident lists.
     */
    public static final class MonitorRuntime {
        public MonitorState state = MonitorState.PENDING;
        /** State to restore when leaving PAUSED. */
        public MonitorState resumeState = null;
        public int consecutiveFailures = 0;
        public Long lastRunAt = null;
        public Long nextRunAt = null;
        public final List<MonitorRun> history = new ArrayList<>();
        public final List<MonitorIncident> incidents = new ArrayList<>();

        public MonitorRuntime copy() {
            MonitorRuntime c = new MonitorRuntime();
            c.state = state;
            c.resumeState = resumeState;
            c.consecutiveFailures = consecutiveFailures;
            c.lastRunAt = lastRunAt;
            c.nextRunAt = nextRunAt;
            c.history.addAll(history);
            c.incidents.addAll(incidents);
            return c;
        }
    }

    /** A monitor as the engine sees it: config + runtime. */
    public static final class Monitor {
        /** Replaced wholesale on update (runtime state is kept). */
        public MonitorConfig config;
        public MonitorRuntime runtime = new MonitorRuntime();
        /** True while a run (scheduled or manual) is in flight. Never persisted. */
        public boolean running = false;
        /** Request id of the in-flight run, for cancellation on pause/delete. */
        public String activeRequestId = null;

        public Monitor(MonitorConfig config) {
            this.config = config;
        }
    }
}
