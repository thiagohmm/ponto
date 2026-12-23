package ponto.adapter.out.monitor;
import ponto.application.port.out.MonitorRepository;
import ponto.domain.model.monitor.*;
import java.time.Instant; import java.util.*; import java.util.concurrent.*;
public final class MonitorScheduler {
  private final MonitorRepository repo; private final MonitorExecutionService service;
  private final ThreadPoolExecutor workers; private final ScheduledExecutorService poller;
  private final Set<Long> running=ConcurrentHashMap.newKeySet(); private final int retentionDays;
  private final long pollGraceSeconds; private final long workerGraceSeconds;
  private volatile boolean stopped; private volatile long lastPrune=0;
  public MonitorScheduler(MonitorRepository repo, MonitorExecutionService service, int maxConcurrent, int retentionDays){
    this(repo, service, maxConcurrent, retentionDays, 5, 10);
  }
  MonitorScheduler(MonitorRepository repo, MonitorExecutionService service, int maxConcurrent, int retentionDays, long pollGraceSeconds, long workerGraceSeconds){
    this.repo=repo; this.service=service; this.retentionDays=retentionDays;
    this.pollGraceSeconds=pollGraceSeconds; this.workerGraceSeconds=workerGraceSeconds;
    workers=new ThreadPoolExecutor(Math.max(1,maxConcurrent), Math.max(1,maxConcurrent), 60, TimeUnit.SECONDS, new LinkedBlockingQueue<>(), r->{ Thread t=new Thread(r,"monitor-worker"); t.setDaemon(true); return t; });
    poller=Executors.newSingleThreadScheduledExecutor(r->{ Thread t=new Thread(r,"monitor-poller"); t.setDaemon(true); return t; });
  }
  public static int envInt(String k,int def,int min,int max){ String v=System.getenv(k); if(v==null||v.isBlank()) return def; try{ return Math.max(min,Math.min(max,Integer.parseInt(v.trim())));}catch(Exception e){ return def; } }
  public void start(){ poller.scheduleWithFixedDelay(this::poll, 0, 1, TimeUnit.SECONDS); }
  void poll(){ if(stopped) return; try{ for(Monitor m: repo.listAll()) if(m.due(Instant.now())) submit(m.id(), false); long now=System.currentTimeMillis(); if(now-lastPrune>3600_000){ lastPrune=now; try{ repo.prune(Instant.now().minusSeconds((long)retentionDays*86400)); }catch(Exception ignored){} } }catch(Exception ignored){} }
  public boolean trySubmit(Monitor m){ return submit(m.id(), false); }
  public boolean runNow(long monitorId){ return repo.findAny(monitorId).filter(m->m.status()!=MonitorStatus.PAUSED).map(m->submit(monitorId, true)).orElse(false); }
  private boolean submit(long id, boolean manual){
    if(stopped || !running.add(id)) return false;
    try {
      workers.execute(()->{
        try {
          if(stopped||Thread.currentThread().isInterrupted()) return;
          // Re-fetch at execution time: edits/pauses/deletes that landed while
          // this task waited in the queue must not fire a stale snapshot.
          Optional<Monitor> fresh = repo.findAny(id);
          if(fresh.isPresent() && fresh.get().status()!=MonitorStatus.PAUSED && (manual || fresh.get().due(Instant.now())))
            service.run(fresh.get());
        } catch(Exception ignored){} finally { running.remove(id); }
      });
    } catch(RejectedExecutionException e){ running.remove(id); return false; }
    return true;
  }
  public boolean isRunning(long id){ return running.contains(id); }
  boolean isStopped(){ return stopped; }
  public void stop(){ stopped=true; poller.shutdown(); try{ poller.awaitTermination(pollGraceSeconds,TimeUnit.SECONDS);}catch(InterruptedException e){ Thread.currentThread().interrupt(); } workers.shutdown(); try{ if(!workers.awaitTermination(workerGraceSeconds,TimeUnit.SECONDS)) workers.shutdownNow(); }catch(InterruptedException e){ Thread.currentThread().interrupt(); workers.shutdownNow(); } }
}
