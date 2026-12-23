package ponto.domain.model.monitor;
import java.time.Instant;
public record Monitor(long id, int companyId, MonitorConfig config, MonitorStatus status, int consecutiveFailures,
    Instant lastRunAt, Instant createdAt, Instant updatedAt, long generation) {
  public Instant nextRunAt(){ if(status==MonitorStatus.PAUSED||lastRunAt==null) return null; return lastRunAt.plusSeconds(config.intervalSeconds()); }
  public boolean due(Instant now){ return status!=MonitorStatus.PAUSED && (lastRunAt==null || !now.isBefore(nextRunAt())); }
  public Monitor withStatus(MonitorStatus s,int failures,Instant last,long gen){ return new Monitor(id,companyId,config,s,failures,last,createdAt,Instant.now(),gen); }
}
