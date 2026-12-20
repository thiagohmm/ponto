package ponto.tools.http.application.port.in;

import java.util.Map;

/**
 * CRUD + lifecycle of availability monitors: create from an existing request
 * (or a manual URL), edit, delete, pause, resume and trigger a manual run.
 *
 * <p>Implementations must guarantee that a run of the same monitor never
 * overlaps another (scheduled or manual), that pausing/deleting mid-run
 * discards the stale result instead of overwriting current state, and that
 * everything survives a restart.
 */
public interface ManageMonitorsUseCase {

    /**
     * Monitor definition as it arrives from the API. Exactly one request
     * source is required: {@code sourceItemId} (snapshot of a collection
     * item) or an explicit {@code request} map (manual URL/method).
     */
    record MonitorInput(
            String name,
            String sourceItemId,
            Map<String, Object> request,
            Integer intervalSeconds,
            Integer timeoutSeconds,
            Integer expectedStatus,
            Long maxResponseMs,
            Integer failureThreshold,
            String jsonPath,
            String jsonExpect
    ) { }

    /** Creates a monitor (state PENDING). Returns the monitor view. */
    Map<String, Object> create(MonitorInput in);

    /** Updates config/thresholds. Returns the monitor view. */
    Map<String, Object> update(String id, MonitorInput in);

    /** Deletes the monitor and its history. Cancels an in-flight run. */
    void delete(String id);

    /** Suspends the schedule; an in-flight run's result is discarded. */
    void pause(String id);

    /** Resumes the schedule from the state kept at pause time. */
    void resume(String id);

    /**
     * Triggers a single run right away. Fails when the monitor is already
     * running (no overlap, requirement 7) or paused. Does not move the
     * regular schedule.
     */
    void runNow(String id);
}
