package ponto.adapter.in.web;
import io.javalin.Javalin; import io.javalin.http.Context;
import ponto.application.port.in.CompanyScope;
import ponto.domain.exception.Bad;
import ponto.domain.model.monitor.*;
import java.time.Instant; import java.util.*;
import java.util.function.Function;
final class MonitorRoutes {
  private final Function<Context,CompanyScope> scope;
  MonitorRoutes(Function<Context,CompanyScope> scope){ this.scope=scope; }
  void register(Javalin app){
    app.get("/api/monitors", this::list);
    app.post("/api/monitors", this::create);
    app.put("/api/monitors/{id}", this::update);
    app.delete("/api/monitors/{id}", this::delete);
    app.post("/api/monitors/{id}/pause", ctx->{ setPaused(ctx,true); });
    app.post("/api/monitors/{id}/resume", ctx->{ setPaused(ctx,false); });
    app.post("/api/monitors/{id}/run", this::run);
    app.get("/api/monitors/{id}/history", this::history);
  }
  private void list(Context ctx){ CompanyScope svc=scope.apply(ctx);
    var hist=svc.monitorHistoryBatch().execute(24,500);
    List<Map<String,Object>> out=new ArrayList<>();
    for(Monitor m: svc.listMonitors().execute()){
      var runs=hist.getOrDefault(m.id(), List.of());
      out.add(view(m, MonitorStats.of(runs), runs.size()>20?runs.subList(0,20):runs)); }
    ctx.json(Map.of("monitors", out)); }
  private void create(Context ctx){ ctx.json(view(scope.apply(ctx).saveMonitor().execute(null, config(ctx.bodyAsClass(Req.class))), null, List.of())); }
  private void update(Context ctx){ long id=id(ctx); ctx.json(view(scope.apply(ctx).saveMonitor().execute(id, config(ctx.bodyAsClass(Req.class))), null, List.of())); }
  private void delete(Context ctx){ scope.apply(ctx).deleteMonitor().execute(id(ctx)); ctx.status(204); }
  private void setPaused(Context ctx, boolean paused){ ctx.json(view(scope.apply(ctx).setMonitorPaused().execute(id(ctx), paused), null, List.of())); }
  private void run(Context ctx){ boolean ok=scope.apply(ctx).runMonitor().execute(id(ctx)); if(!ok){ ctx.status(409).json(Map.of("error","Execução já em andamento para este monitor.")); return; } ctx.json(Map.of("ok",true)); }
  private void history(Context ctx){ int hours=parseIntOr(ctx.queryParam("hours"),24); int limit=parseIntOr(ctx.queryParam("limit"),100);
    var runs=scope.apply(ctx).monitorHistory().execute(id(ctx), hours, limit);
    List<Map<String,Object>> out=new ArrayList<>(); for(MonitorRun r:runs) out.add(run(r));
    ctx.json(Map.of("history", out, "stats", stats(MonitorStats.of(runs)))); }
  static MonitorConfig config(Req r){ if(r==null) throw new Bad("Corpo inválido."); return MonitorConfig.of(r.name(), r.requestId(), r.environmentId(), num(r.intervalSeconds(),60), num(r.timeoutSeconds(),30), num(r.expectedStatus(),200), numL(r.maxLatencyMs(),0), num(r.failureThreshold(),3), r.jsonPath(), r.jsonExpected()); }
  private static int parseIntOr(String v,int def){ try{ return v==null?def:Integer.parseInt(v); }catch(Exception e){ return def; } }
  private static int num(Integer v,int def){ return v==null?def:v; } private static long numL(Long v,long def){ return v==null?def:v; }
  private static long id(Context ctx){ try{ return Long.parseLong(ctx.pathParam("id")); }catch(Exception e){ throw new Bad("id inválido"); } }
  static Map<String,Object> view(Monitor m, MonitorStats.Stats stats, List<MonitorRun> recent){
    Map<String,Object> o=new LinkedHashMap<>(); o.put("id",m.id()); o.put("companyId",m.companyId()); o.put("name",m.config().name());
    o.put("requestId",m.config().requestId()); o.put("environmentId",m.config().environmentId()); o.put("intervalSeconds",m.config().intervalSeconds());
    o.put("timeoutSeconds",m.config().timeoutSeconds()); o.put("expectedStatus",m.config().expectedStatus()); o.put("maxLatencyMs",m.config().maxLatencyMs());
    o.put("failureThreshold",m.config().failureThreshold()); o.put("jsonPath",m.config().jsonPath()); o.put("jsonExpected",m.config().jsonExpected());
    o.put("status",m.status().name()); o.put("consecutiveFailures",m.consecutiveFailures());
    o.put("lastRunAt", m.lastRunAt()==null?null:m.lastRunAt().toString()); o.put("nextRunAt", m.nextRunAt()==null?null:m.nextRunAt().toString());
    if(stats!=null) o.put("stats24h", stats(stats)); List<Map<String,Object>> rec=new ArrayList<>(); for(MonitorRun r:recent) rec.add(run(r)); o.put("recent", rec);
    return o; }
  static Map<String,Object> stats(MonitorStats.Stats s){ Map<String,Object> o=new LinkedHashMap<>(); o.put("availabilityPercent",s.availabilityPercent()); o.put("avgLatencyMs",s.avgLatencyMs()); o.put("p95LatencyMs",s.p95LatencyMs()); o.put("total",s.total()); o.put("ok",s.ok()); return o; }
  static Map<String,Object> run(MonitorRun r){ Map<String,Object> o=new LinkedHashMap<>(); o.put("id",r.id()); o.put("monitorId",r.monitorId()); o.put("executedAt",r.executedAt().toString()); o.put("httpStatus",r.httpStatus()); o.put("latencyMs",r.latencyMs()); o.put("ok",r.ok()); o.put("validationPassed",r.validationPassed()); o.put("validationSkipped",r.validationSkipped()); o.put("error",r.error()); return o; }
  record Req(String name, String requestId, String environmentId, Integer intervalSeconds, Integer timeoutSeconds, Integer expectedStatus, Long maxLatencyMs, Integer failureThreshold, String jsonPath, String jsonExpected) {}
}
