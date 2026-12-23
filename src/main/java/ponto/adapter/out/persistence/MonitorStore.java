package ponto.adapter.out.persistence;
import ponto.application.port.out.*;
import ponto.domain.exception.*;
import ponto.domain.model.monitor.*;
import java.sql.*; import java.time.*; import java.util.*;
public final class MonitorStore implements MonitorRepository, MonitorCollectionPort {
  private final Db db; public MonitorStore(Db db){ this.db=db; }
  private static Instant ts(Timestamp t){ return t==null?null:t.toInstant(); }
  private static Monitor map(ResultSet rs) throws SQLException {
    MonitorConfig c=MonitorConfig.of(rs.getString("name"), rs.getString("request_id"), rs.getString("environment_id"),
      rs.getInt("interval_seconds"), rs.getInt("timeout_seconds"), rs.getInt("expected_status"),
      rs.getLong("max_latency_ms"), rs.getInt("failure_threshold"), rs.getString("json_path"), rs.getString("json_expected"));
    return new Monitor(rs.getLong("id"), rs.getInt("company_id"), c, MonitorStatus.of(rs.getString("status")),
      rs.getInt("consecutive_failures"), ts(rs.getTimestamp("last_run_at")), ts(rs.getTimestamp("created_at")), ts(rs.getTimestamp("updated_at")), rs.getLong("generation"));
  }
  private static final String COLS="id,company_id,name,request_id,environment_id,interval_seconds,timeout_seconds,expected_status,max_latency_ms,failure_threshold,json_path,json_expected,status,consecutive_failures,last_run_at,created_at,updated_at,generation";
  public Monitor create(int companyId, MonitorConfig cfg){ return db.transaction(() -> {
    try (var q=db.conn().prepareStatement("INSERT INTO monitor(company_id,name,request_id,environment_id,interval_seconds,timeout_seconds,expected_status,max_latency_ms,failure_threshold,json_path,json_expected,status,consecutive_failures,generation) VALUES(?,?,?,?,?,?,?,?,?,?,?, 'PENDING',0,1) RETURNING "+COLS)){
      bind(q,1,companyId,cfg); try(var rs=q.executeQuery()){ rs.next(); return map(rs);} } catch(SQLException e){ throw new Problema("monitor: "+Db.clean(e.getMessage())); } }); }
  public Monitor update(int companyId, long id, MonitorConfig cfg){ return db.transaction(() -> {
    try (var q=db.conn().prepareStatement("UPDATE monitor SET name=?,request_id=?,environment_id=?,interval_seconds=?,timeout_seconds=?,expected_status=?,max_latency_ms=?,failure_threshold=?,json_path=?,json_expected=?,generation=generation+1,updated_at=now() WHERE id=? AND company_id=? RETURNING "+COLS)){
      bind(q,1,companyId,cfg); q.setLong(12,id); q.setInt(13,companyId);
      try(var rs=q.executeQuery()){ if(!rs.next()) throw new NotFound("Monitor não encontrado."); return map(rs);} } catch(SQLException e){ throw new Problema("monitor: "+Db.clean(e.getMessage())); } }); }
  private static void bind(PreparedStatement q,int off,int companyId,MonitorConfig c) throws SQLException {
    if(off==1){ q.setInt(1,companyId); q.setString(2,c.name()); q.setString(3,c.requestId()); q.setString(4,c.environmentId()); q.setInt(5,c.intervalSeconds()); q.setInt(6,c.timeoutSeconds()); q.setInt(7,c.expectedStatus()); q.setLong(8,c.maxLatencyMs()); q.setInt(9,c.failureThreshold()); q.setString(10,c.jsonPath()); q.setString(11,c.jsonExpected()); }
    else { q.setString(off,c.name()); q.setString(off+1,c.requestId()); q.setString(off+2,c.environmentId()); q.setInt(off+3,c.intervalSeconds()); q.setInt(off+4,c.timeoutSeconds()); q.setInt(off+5,c.expectedStatus()); q.setLong(off+6,c.maxLatencyMs()); q.setInt(off+7,c.failureThreshold()); q.setString(off+8,c.jsonPath()); q.setString(off+9,c.jsonExpected()); } }
  public void delete(int companyId,long id){ db.transaction(() -> { try(var q=db.conn().prepareStatement("DELETE FROM monitor WHERE id=? AND company_id=?")){ q.setLong(1,id); q.setInt(2,companyId); if(q.executeUpdate()==0) throw new NotFound("Monitor não encontrado."); } catch(SQLException e){ throw new Problema("monitor: "+Db.clean(e.getMessage())); } }); }
  public Monitor setPaused(int companyId,long id,boolean paused){ return db.transaction(() -> {
    try(var q=db.conn().prepareStatement("UPDATE monitor SET status=?,generation=generation+1,updated_at=now() WHERE id=? AND company_id=? RETURNING "+COLS)){
      q.setString(1, paused?"PAUSED":"PENDING"); q.setLong(2,id); q.setInt(3,companyId);
      try(var rs=q.executeQuery()){ if(!rs.next()) throw new NotFound("Monitor não encontrado."); return map(rs);} } catch(SQLException e){ throw new Problema("monitor: "+Db.clean(e.getMessage())); } }); }
  public Optional<Monitor> find(int companyId,long id){ return db.transaction(() -> { try(var q=db.conn().prepareStatement("SELECT "+COLS+" FROM monitor WHERE id=? AND company_id=?")){ q.setLong(1,id); q.setInt(2,companyId); try(var rs=q.executeQuery()){ return rs.next()?Optional.of(map(rs)):Optional.empty(); } } catch(SQLException e){ throw new Problema("monitor: "+Db.clean(e.getMessage())); } }); }
  public Optional<Monitor> findById(long id){ return db.transaction(() -> { try(var q=db.conn().prepareStatement("SELECT "+COLS+" FROM monitor WHERE id=?")){ q.setLong(1,id); try(var rs=q.executeQuery()){ return rs.next()?Optional.of(map(rs)):Optional.empty(); } } catch(SQLException e){ throw new Problema("monitor: "+Db.clean(e.getMessage())); } }); }
  public List<Monitor> list(int companyId){ return db.transaction(() -> { try(var q=db.conn().prepareStatement("SELECT "+COLS+" FROM monitor WHERE company_id=? ORDER BY id")){ q.setInt(1,companyId); return collect(q); } catch(SQLException e){ throw new Problema("monitor: "+Db.clean(e.getMessage())); } }); }
  public List<Monitor> listAll(){ return db.transaction(() -> { try(var q=db.conn().prepareStatement("SELECT "+COLS+" FROM monitor ORDER BY id")){ return collect(q); } catch(SQLException e){ throw new Problema("monitor: "+Db.clean(e.getMessage())); } }); }
  private static List<Monitor> collect(PreparedStatement q) throws SQLException { List<Monitor> out=new ArrayList<>(); try(var rs=q.executeQuery()){ while(rs.next()) out.add(map(rs)); } return out; }
  public boolean recordRun(MonitorRun run, MonitorStatus newStatus, int newFailures, long generation){ return db.transaction(() -> {
    try {
      // Row lock serializes against update/pause/delete: the generation and
      // status checks below cannot go stale before the history insert commits.
      int companyId;
      try(var q=db.conn().prepareStatement("SELECT company_id,status,generation FROM monitor WHERE id=? FOR UPDATE")){ q.setLong(1,run.monitorId()); try(var rs=q.executeQuery()){
        if(!rs.next()||rs.getLong("generation")!=generation) return false; if(MonitorStatus.PAUSED==MonitorStatus.of(rs.getString("status"))) return false; companyId=rs.getInt("company_id"); } }
      try(var q=db.conn().prepareStatement("INSERT INTO monitor_run(monitor_id,company_id,executed_at,http_status,latency_ms,ok,validation_passed,validation_skipped,error) VALUES(?,?,?,?,?,?,?,?,?)")){
        q.setLong(1,run.monitorId()); q.setInt(2,companyId); q.setTimestamp(3,Timestamp.from(run.executedAt()));
        if(run.httpStatus()==null) q.setNull(4,Types.INTEGER); else q.setInt(4,run.httpStatus()); q.setLong(5,run.latencyMs()); q.setBoolean(6,run.ok()); q.setBoolean(7,run.validationPassed()); q.setBoolean(8,run.validationSkipped()); q.setString(9,run.error()==null?"":run.error()); q.executeUpdate(); }
      try(var q=db.conn().prepareStatement("UPDATE monitor SET status=?,consecutive_failures=?,last_run_at=?,updated_at=now() WHERE id=? AND generation=?")){
        q.setString(1,newStatus.name()); q.setInt(2,newFailures); q.setTimestamp(3,Timestamp.from(run.executedAt())); q.setLong(4,run.monitorId()); q.setLong(5,generation);
        if(q.executeUpdate()==0) throw new IllegalStateException("monitor changed under row lock"); }
      return true;
    } catch(SQLException e){ throw new Problema("monitor: "+Db.clean(e.getMessage())); } }); }
  public List<MonitorRun> history(int companyId,long monitorId,Instant since,int limit){ return db.transaction(() -> {
    try(var q=db.conn().prepareStatement("SELECT id,monitor_id,executed_at,http_status,latency_ms,ok,validation_passed,validation_skipped,error FROM monitor_run WHERE company_id=? AND monitor_id=? AND executed_at>=? ORDER BY executed_at DESC,id DESC LIMIT ?")){
      q.setInt(1,companyId); q.setLong(2,monitorId); q.setTimestamp(3,Timestamp.from(since)); q.setInt(4,limit); List<MonitorRun> out=new ArrayList<>();
      try(var rs=q.executeQuery()){ while(rs.next()) out.add(mapRun(rs)); } return out; }
    catch(SQLException e){ throw new Problema("monitor: "+Db.clean(e.getMessage())); } }); }
  public Map<Long,List<MonitorRun>> historyBatch(int companyId,Instant since,int perMonitorLimit){ return db.transaction(() -> {
    try(var q=db.conn().prepareStatement("SELECT id,monitor_id,executed_at,http_status,latency_ms,ok,validation_passed,validation_skipped,error FROM (SELECT r.*, row_number() OVER (PARTITION BY r.monitor_id ORDER BY r.executed_at DESC, r.id DESC) rn FROM monitor_run r WHERE r.company_id=? AND r.executed_at>=?) x WHERE x.rn<=?")){
      q.setInt(1,companyId); q.setTimestamp(2,Timestamp.from(since)); q.setInt(3,perMonitorLimit);
      Map<Long,List<MonitorRun>> out=new LinkedHashMap<>();
      try(var rs=q.executeQuery()){ while(rs.next()) out.computeIfAbsent(rs.getLong("monitor_id"), k->new ArrayList<>()).add(mapRun(rs)); }
      return out; }
    catch(SQLException e){ throw new Problema("monitor: "+Db.clean(e.getMessage())); } }); }
  private static MonitorRun mapRun(ResultSet rs) throws SQLException {
    return new MonitorRun(rs.getLong("id"),rs.getLong("monitor_id"),ts(rs.getTimestamp("executed_at")), rs.getObject("http_status")==null?null:rs.getInt("http_status"), rs.getLong("latency_ms"), rs.getBoolean("ok"), rs.getBoolean("validation_passed"), rs.getBoolean("validation_skipped"), rs.getString("error")); }
  public void prune(Instant before){ db.transaction(() -> { try(var q=db.conn().prepareStatement("DELETE FROM monitor_run WHERE executed_at<?")){ q.setTimestamp(1,Timestamp.from(before)); q.executeUpdate(); } catch(SQLException e){ throw new Problema("monitor: "+Db.clean(e.getMessage())); } }); }
  @SuppressWarnings("unchecked") public Map<String,Object> loadCollection(int companyId){
    return db.transaction(() -> { try(var q=db.conn().prepareStatement("SELECT blob FROM http_client_collection WHERE company_id=?")){ q.setInt(1,companyId); try(var rs=q.executeQuery()){ if(!rs.next()) return Map.of("items",List.of()); return new tools.jackson.databind.json.JsonMapper().readValue(rs.getString(1), Map.class); } } catch(SQLException e){ throw new Problema("monitor: "+Db.clean(e.getMessage())); } catch(Exception e){ return Map.of("items",List.of()); } }); }
}
