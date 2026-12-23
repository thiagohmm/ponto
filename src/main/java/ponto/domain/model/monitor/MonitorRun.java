package ponto.domain.model.monitor;
import java.time.Instant;
public record MonitorRun(long id, long monitorId, Instant executedAt, Integer httpStatus, long latencyMs,
    boolean ok, boolean validationPassed, boolean validationSkipped, String error) {}
