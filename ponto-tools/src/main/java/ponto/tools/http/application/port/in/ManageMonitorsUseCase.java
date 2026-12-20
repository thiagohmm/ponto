package ponto.tools.http.application.port.in;

import java.util.List;
import java.util.Map;

/** Inbound port: lifecycle of availability monitors (create/edit/delete/pause/resume/settings/history). */
public interface ManageMonitorsUseCase {

    record MonitorCommand(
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
            boolean validationEnabled
    ) { }

    /** List of monitor views (config + 24h metrics + recent runs + running flag). */
    List<Map<String, Object>> list();

    /** One monitor view, or null when missing. */
    Map<String, Object> get(String id);

    Map<String, Object> create(MonitorCommand cmd);

    Map<String, Object> update(String id, MonitorCommand cmd);

    boolean delete(String id);

    /** Pauses/resumes a monitor. Returns the updated view, or null when missing. */
    Map<String, Object> setPaused(String id, boolean paused);

    /** History + incidents for a monitor. */
    Map<String, Object> history(String id, int limit);

    Map<String, Object> settings();

    /** Body may contain: maxConcurrent (int), historyLimit (int). */
    Map<String, Object> updateSettings(Map<String, Object> body);
}
