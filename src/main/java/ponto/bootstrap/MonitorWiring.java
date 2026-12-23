package ponto.bootstrap;
import ponto.adapter.out.monitor.*;
import ponto.application.port.in.monitor.*;
import ponto.application.port.out.*;
import ponto.application.usecase.monitor.MonitorInteractors;
import ponto.adapter.out.persistence.MonitorStore;
import ponto.domain.exception.NotFound;
import ponto.domain.model.monitor.*;
import java.util.function.IntSupplier;
final class MonitorWiring {
  static final class Runtime { volatile MonitorScheduler scheduler; }
  private final MonitorRepository repo; private final Runtime runtime; private final IntSupplier companyId;
  private final MonitorInteractors.All all;
  MonitorWiring(MonitorRepository repo, Runtime runtime, IntSupplier companyId){ this.repo=repo; this.runtime=runtime; this.companyId=companyId; this.all=MonitorInteractors.create(repo, companyId); }
  ListMonitorsQuery listMonitors(){ return all.list(); }
  SaveMonitorUseCase saveMonitor(){ return all.save(); }
  DeleteMonitorUseCase deleteMonitor(){ return all.delete(); }
  SetMonitorPausedUseCase setMonitorPaused(){ return all.pause(); }
  MonitorHistoryQuery monitorHistory(){ return all.history(); }
  RunMonitorUseCase runMonitor(){ return id -> {
    MonitorScheduler s=runtime.scheduler; if(s==null) return false;
    repo.find(companyId.getAsInt(), id).orElseThrow(()->new NotFound("Monitor não encontrado.")); return s.runNow(id); }; }
  void start(MonitorCollectionPort collections){
    if(runtime.scheduler!=null) return;
    MonitorExecutionService svc=new MonitorExecutionService(repo, collections, new MonitorHttpExecutor());
    MonitorScheduler s=new MonitorScheduler(repo, svc, MonitorScheduler.envInt("PONTO_MONITOR_MAX_CONCURRENT",4,1,32), MonitorScheduler.envInt("PONTO_MONITOR_RETENTION_DAYS",30,1,365));
    runtime.scheduler=s; s.start(); }
  void stop(){ if(runtime.scheduler!=null){ runtime.scheduler.stop(); runtime.scheduler=null; } }
}
