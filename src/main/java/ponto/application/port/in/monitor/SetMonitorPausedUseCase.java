package ponto.application.port.in.monitor;
import ponto.domain.model.monitor.Monitor; public interface SetMonitorPausedUseCase { Monitor execute(long id, boolean paused); }
