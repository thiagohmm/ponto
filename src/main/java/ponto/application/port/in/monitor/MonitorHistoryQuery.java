package ponto.application.port.in.monitor;
import ponto.domain.model.monitor.MonitorRun; import java.util.List; public interface MonitorHistoryQuery { List<MonitorRun> execute(long monitorId, int hours, int limit); }
