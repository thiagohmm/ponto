package ponto.application.port.in.monitor;
import ponto.domain.model.monitor.*; public interface SaveMonitorUseCase { Monitor execute(Long id, MonitorConfig config); }
