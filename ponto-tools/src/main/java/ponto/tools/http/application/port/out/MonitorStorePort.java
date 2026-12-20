package ponto.tools.http.application.port.out;

import ponto.tools.http.domain.monitor.MonitorDomain;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * Durable monitor state: configs, runtime state and run history in one file.
 * Implementations must write atomically and be safe under concurrent access.
 */
public interface MonitorStorePort {
    Path path();
    MonitorDomain.MonitorSettings settings() throws IOException;
    void saveSettings(MonitorDomain.MonitorSettings settings) throws IOException;

    List<MonitorDomain.MonitorConfig> list() throws IOException;
    MonitorDomain.MonitorConfig find(String id) throws IOException;
    /** Upsert config; preserves existing state/history. Returns the stored config. */
    MonitorDomain.MonitorConfig save(MonitorDomain.MonitorConfig config) throws IOException;
    void delete(String id) throws IOException;

    MonitorDomain.MonitorState state(String id) throws IOException;
    /** All runtime states in a single read (scheduler hot path). */
    Map<String, MonitorDomain.MonitorState> states() throws IOException;
    /** Atomically applies a new state and appends a run, pruning history by retention. */
    void recordRun(String id, MonitorDomain.MonitorState newState, MonitorDomain.MonitorRun run,
                   MonitorDomain.MonitorSettings settings) throws IOException;
    /** Atomically sets state only (pause/resume/schedule changes). */
    void updateState(String id, MonitorDomain.MonitorState state) throws IOException;

    List<MonitorDomain.MonitorRun> history(String id, int limit) throws IOException;
    void prune(Instant now, MonitorDomain.MonitorSettings settings) throws IOException;
}
