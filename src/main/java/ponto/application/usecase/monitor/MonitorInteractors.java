package ponto.application.usecase.monitor;
import ponto.application.port.in.monitor.*;
import ponto.application.port.out.MonitorRepository;
import ponto.domain.exception.NotFound;
import ponto.domain.model.monitor.*;
import java.time.Instant; import java.util.List; import java.util.function.IntSupplier;
public final class MonitorInteractors {
  public record All(ListMonitorsQuery list, SaveMonitorUseCase save, DeleteMonitorUseCase delete,
      SetMonitorPausedUseCase pause, MonitorHistoryQuery history, MonitorHistoryBatchQuery historyBatch) {}
  public static All create(MonitorRepository repo, IntSupplier companyId){
    return new All(
      () -> repo.list(companyId.getAsInt()),
      (id, cfg) -> id==null ? repo.create(companyId.getAsInt(), cfg) : repo.update(companyId.getAsInt(), id, cfg),
      id -> { repo.delete(companyId.getAsInt(), id); },
      (id, paused) -> repo.setPaused(companyId.getAsInt(), id, paused),
      (mid, hours, limit) -> repo.history(companyId.getAsInt(), mid, Instant.now().minusSeconds((long)Math.max(1,hours)*3600), Math.min(500, Math.max(1,limit))),
      (hours, limit) -> repo.historyBatch(companyId.getAsInt(), Instant.now().minusSeconds((long)Math.max(1,hours)*3600), Math.min(500, Math.max(1,limit)))
    );
  }
}