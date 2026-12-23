package ponto.application.port.in.monitor;
public interface MonitorScope {
  ListMonitorsQuery listMonitors(); SaveMonitorUseCase saveMonitor(); DeleteMonitorUseCase deleteMonitor();
  SetMonitorPausedUseCase setMonitorPaused(); RunMonitorUseCase runMonitor(); MonitorHistoryQuery monitorHistory();
  MonitorHistoryBatchQuery monitorHistoryBatch();
}