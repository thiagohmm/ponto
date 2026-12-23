package ponto.adapter.out.monitor;
import ponto.application.port.out.*;
import ponto.domain.model.monitor.*;
import java.time.Instant;
public final class MonitorExecutionService {
  private final MonitorRepository repo; private final MonitorCollectionPort collections; private final MonitorHttpPort http;
  public MonitorExecutionService(MonitorRepository r, MonitorCollectionPort c, MonitorHttpPort h){ repo=r; collections=c; http=h; }
  public void run(Monitor monitor){
    if(Thread.currentThread().isInterrupted()) return;
    Instant now=Instant.now(); MonitorConfig cfg=monitor.config();
    RequestResolver.Resolved resolved;
    try { resolved=RequestResolver.resolve(collections.loadCollection(monitor.companyId()), cfg.requestId(), cfg.environmentId()); }
    catch(Exception e){ record(monitor,now,0,0,false,null,true,SecretSanitizer.sanitize("falha ao carregar collection")); return; }
    if(resolved==null){ record(monitor,now,0,0,false,null,true,"requisição não encontrada na collection"); return; }
    var res=http.execute(resolved, cfg.timeoutSeconds());
    if(Thread.currentThread().isInterrupted()) return;
    boolean transportOk=res.error()==null;
    Boolean validation=null; boolean skipped=!cfg.hasJsonCheck();
    if(cfg.hasJsonCheck()&&transportOk){
      if(res.bodyTruncated()) skipped=true;
      else { validation=JsonFieldValidator.check(res.body(), cfg.jsonPath(), cfg.jsonExpected()); if(validation==null) validation=false; }
    }
    var outcome=MonitorTransitions.evaluate(transportOk, res.status(), cfg.expectedStatus(), res.latencyMs(), cfg.maxLatencyMs(), validation);
    boolean ok=outcome==MonitorTransitions.Outcome.SUCCESS||outcome==MonitorTransitions.Outcome.SLOW;
    record(monitor,now,res.status(),res.latencyMs(),ok, validation, skipped, outcome, res.error());
  }
  private void record(Monitor m,Instant now,int status,long latency,boolean ok,Boolean validation,boolean skipped,String error){
    var t=MonitorTransitions.apply(m.status(), m.consecutiveFailures(), MonitorTransitions.Outcome.FAILURE, m.config().failureThreshold());
    repo.recordRun(new MonitorRun(0,m.id(),now,status==0?null:status,latency,ok,validation!=null&&validation,skipped, SecretSanitizer.sanitize(error)), t.status(), t.consecutiveFailures(), m.generation());
  }
  private void record(Monitor m,Instant now,int status,long latency,boolean ok,Boolean validation,boolean skipped,MonitorTransitions.Outcome outcome,String error){
    var t=MonitorTransitions.apply(m.status(), m.consecutiveFailures(), outcome, m.config().failureThreshold());
    repo.recordRun(new MonitorRun(0,m.id(),now,status==0?null:status,latency,ok,validation!=null&&validation,skipped, SecretSanitizer.sanitize(error)), t.status(), t.consecutiveFailures(), m.generation());
  }
}
