package ponto.application.port.out;
import ponto.domain.model.monitor.*;
import java.time.Instant; import java.util.LinkedHashMap; import java.util.List; import java.util.Map; import java.util.Optional;
public interface MonitorRepository {
  Monitor create(int companyId, MonitorConfig config);
  Monitor update(int companyId, long id, MonitorConfig config);
  void delete(int companyId, long id);
  Monitor setPaused(int companyId, long id, boolean paused);
  Optional<Monitor> find(int companyId, long id);
  List<Monitor> list(int companyId);
  List<Monitor> listAll();
  boolean recordRun(MonitorRun run, MonitorStatus newStatus, int newFailures, long generation);
  List<MonitorRun> history(int companyId, long monitorId, Instant since, int limit);
  void prune(Instant before);
  default Optional<Monitor> findAny(long id){ return findById(id); }
  default Optional<Monitor> findById(long id){ return listAll().stream().filter(m->m.id()==id).findFirst(); }
  default Map<Long,List<MonitorRun>> historyBatch(int companyId, Instant since, int perMonitorLimit){
    Map<Long,List<MonitorRun>> out=new LinkedHashMap<>();
    for(Monitor m: list(companyId)) out.put(m.id(), history(companyId, m.id(), since, perMonitorLimit));
    return out;
  }
}