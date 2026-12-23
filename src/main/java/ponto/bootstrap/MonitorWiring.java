package ponto.bootstrap;
import ponto.adapter.out.monitor.*;
import ponto.application.port.in.monitor.*;
import ponto.application.port.out.*;
import ponto.application.usecase.monitor.MonitorInteractors;
import ponto.domain.exception.Conflict;
import ponto.domain.exception.NotFound;
import ponto.domain.model.monitor.*;
import java.util.function.IntSupplier;
final class MonitorWiring {
  static final class Runtime { volatile MonitorScheduler scheduler; volatile MonitorHttpExecutor http; }
  interface SchedulerFactory { MonitorScheduler create(MonitorRepository repo, MonitorExecutionService svc); }
  private final MonitorRepository repo; private final Runtime runtime; private final IntSupplier companyId;
  private final SchedulerFactory schedulerFactory;
  private final MonitorInteractors.All all;
  MonitorWiring(MonitorRepository repo, Runtime runtime, IntSupplier companyId){
    this(repo, runtime, companyId, (r, svc) -> new MonitorScheduler(r, svc, MonitorScheduler.envInt("PONTO_MONITOR_MAX_CONCURRENT",4,1,32), MonitorScheduler.envInt("PONTO_MONITOR_RETENTION_DAYS",30,1,365)));
  }
  MonitorWiring(MonitorRepository repo, Runtime runtime, IntSupplier companyId, SchedulerFactory schedulerFactory){
    this.repo=repo; this.runtime=runtime; this.companyId=companyId; this.schedulerFactory=schedulerFactory; this.all=MonitorInteractors.create(repo, companyId);
  }
  ListMonitorsQuery listMonitors(){ return all.list(); }
  SaveMonitorUseCase saveMonitor(){ return all.save(); }
  DeleteMonitorUseCase deleteMonitor(){ return all.delete(); }
  SetMonitorPausedUseCase setMonitorPaused(){ return all.pause(); }
  MonitorHistoryQuery monitorHistory(){ return all.history(); }
  MonitorHistoryBatchQuery monitorHistoryBatch(){ return all.historyBatch(); }
  RunMonitorUseCase runMonitor(){ return id -> {
    MonitorScheduler s=runtime.scheduler; if(s==null) throw new Conflict("Monitores não estão agendados nesta instância.");
    repo.find(companyId.getAsInt(), id).orElseThrow(()->new NotFound("Monitor não encontrado.")); return s.runNow(id); }; }
  synchronized void start(MonitorCollectionPort collections){
    if(runtime.scheduler!=null) return;
    MonitorHttpExecutor http=new MonitorHttpExecutor();
    MonitorExecutionService svc=new MonitorExecutionService(repo, collections, http);
    MonitorScheduler s=schedulerFactory.create(repo, svc);
    runtime.http=http; runtime.scheduler=s; s.start();
  }
  synchronized void stop(){
    MonitorScheduler s=runtime.scheduler; MonitorHttpExecutor http=runtime.http;
    runtime.scheduler=null; runtime.http=null;
    if(s!=null) s.stop();
    if(http!=null) http.close();
  }
}