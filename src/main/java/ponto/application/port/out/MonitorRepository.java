package ponto.application.port.out;
import ponto.domain.model.monitor.*;
import java.time.Instant; import java.util.List; import java.util.Optional;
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
  default Optional<Monitor> findAny(long id){ return listAll().stream().filter(m->m.id()==id).findFirst(); }
}
