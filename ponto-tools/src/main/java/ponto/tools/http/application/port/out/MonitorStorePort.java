package ponto.tools.http.application.port.out;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/**
 * Persistence for monitors: one JSON document on disk (same location and
 * atomic-write style as the collection), holding every monitor's config,
 * runtime state, history and incidents. Implemented by
 * {@code ponto.tools.http.adapter.out.storage.MonitorStore}.
 */
public interface MonitorStorePort {
    Path path();

    /** Raw monitor entries (config + runtime). Empty list when nothing stored. */
    List<Map<String, Object>> loadMonitors();

    /** Atomically replaces the whole document. */
    void saveMonitors(List<Map<String, Object>> monitors);
}
