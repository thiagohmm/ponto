package ponto.tools.http.application.port.in;

import ponto.tools.http.domain.monitor.MonitorDomain;

import java.io.IOException;
import java.time.Instant;
import java.util.List;

/** Inbound port for monitor CRUD, pause/resume, manual runs and reporting. */
public interface ManageMonitorsUseCase {

    MonitorDomain.MonitorConfig create(MonitorDomain.MonitorConfig config) throws IOException;
    MonitorDomain.MonitorConfig update(String id, MonitorDomain.MonitorConfig config) throws IOException;
    void delete(String id) throws IOException;
    MonitorDomain.MonitorConfig pause(String id) throws IOException;
    MonitorDomain.MonitorConfig resume(String id) throws IOException;
    /** Returns true when a run was accepted (false if already running / paused / missing). */
    boolean runNow(String id) throws IOException;

    List<MonitorDomain.MonitorConfig> list() throws IOException;
    MonitorDomain.MonitorState state(String id) throws IOException;
    MonitorDomain.MonitorStats stats(String id) throws IOException;
    List<MonitorDomain.MonitorRun> history(String id, int limit) throws IOException;
    MonitorDomain.MonitorSettings settings() throws IOException;
    MonitorDomain.MonitorSettings saveSettings(MonitorDomain.MonitorSettings settings) throws IOException;

    void start();
    void stop();
    boolean isRunning(String id);
}
