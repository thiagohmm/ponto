package ponto.tools.http.application.port.in;

import java.util.Map;

/** Inbound port: manual execution of a monitor on demand. */
public interface RunMonitorUseCase {
    /** Triggers an immediate run. Returns the monitor view (or null when missing). */
    Map<String, Object> runNow(String id);
}
