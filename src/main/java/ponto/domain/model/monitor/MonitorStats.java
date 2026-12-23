package ponto.domain.model.monitor;
import java.util.*;
public final class MonitorStats {
  private MonitorStats(){}
  public record Stats(double availabilityPercent, double avgLatencyMs, double p95LatencyMs, long total, long ok) {}
  public static Stats of(List<MonitorRun> runs){
    if(runs==null||runs.isEmpty()) return new Stats(0,0,0,0,0);
    long ok=runs.stream().filter(MonitorRun::ok).count();
    double avg=runs.stream().mapToLong(MonitorRun::latencyMs).average().orElse(0);
    List<Long> sorted=runs.stream().mapToLong(MonitorRun::latencyMs).boxed().sorted().toList();
    double p95=percentile(sorted,95);
    return new Stats(Math.round(1000.0*ok/runs.size())/10.0, Math.round(avg*10.0)/10.0, p95, runs.size(), ok);
  }
  static double percentile(List<Long> sorted,double p){
    if(sorted.isEmpty()) return 0;
    int idx=(int)Math.ceil(p/100.0*sorted.size())-1; return sorted.get(Math.max(0,Math.min(sorted.size()-1,idx)));
  }
}
