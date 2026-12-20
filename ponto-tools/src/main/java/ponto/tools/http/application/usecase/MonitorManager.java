package ponto.tools.http.application.usecase;

import ponto.tools.http.application.port.in.ManageMonitorsUseCase;
import ponto.tools.http.application.port.in.SendHttpRequestUseCase;
import ponto.tools.http.application.port.out.CollectionStorePort;
import ponto.tools.http.application.port.out.JsonPort;
import ponto.tools.http.application.port.out.MonitorStorePort;
import ponto.tools.http.domain.HttpModels;
import ponto.tools.http.domain.monitor.MonitorDomain;
import ponto.tools.http.domain.monitor.MonitorEvaluator;

import java.io.IOException;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;

/**
 * Monitor CRUD + backend scheduler. The scheduler runs on its own threads
 * (independent of any browser), guards each monitor with a per-monitor
 * running-set and a global semaphore, and guards every completion with a
 * per-monitor slot: a lock that serializes CRUD mutations against the final
 * write of an execution, plus a generation counter (and a {@code valid} flag
 * cleared on delete) so pause/delete/edit during a run can never be
 * overwritten by a stale execution — not even in the window between the
 * generation check and the store write.
 *
 * Missed intervals are coalesced: at most one run per monitor per tick and
 * {@code nextRunAt} is fixed-delay from completion, never a catch-up burst.
 */
public final class MonitorManager implements ManageMonitorsUseCase {

    /** Runtime coordination for one monitor id. Slots are removed on delete,
     *  so the map stays bounded by live monitors (no unbounded growth). */
    private static final class Slot {
        final ReentrantLock lock = new ReentrantLock();
        volatile long generation;
        volatile boolean valid = true;
    }

    private final MonitorStorePort store;
    private final CollectionStorePort collection;
    private final SendHttpRequestUseCase send;
    private final JsonPort json;
    private final Supplier<Instant> nowSupplier;

    private final Set<String> running = ConcurrentHashMap.newKeySet();
    private final ConcurrentHashMap<String, Slot> slots = new ConcurrentHashMap<>();
    private final AtomicInteger inFlight = new AtomicInteger();
    private volatile Semaphore global = new Semaphore(4, true);
    private volatile ScheduledExecutorService ticker;
    private volatile ExecutorService workers;
    private volatile boolean stopping;
    private volatile Instant lastPrune = Instant.EPOCH;

    public MonitorManager(MonitorStorePort store, CollectionStorePort collection,
                          SendHttpRequestUseCase send, JsonPort json) {
        this(store, collection, send, json, Instant::now);
    }

    public MonitorManager(MonitorStorePort store, CollectionStorePort collection,
                          SendHttpRequestUseCase send, JsonPort json, Supplier<Instant> nowSupplier) {
        this.store = store; this.collection = collection; this.send = send; this.json = json; this.nowSupplier = nowSupplier;
    }

    private Slot slotFor(String id) { return slots.computeIfAbsent(id, k -> new Slot()); }

    // —— lifecycle ——

    @Override public synchronized void start() {
        if (ticker != null && !ticker.isShutdown()) return;
        stopping = false;
        workers = Executors.newCachedThreadPool(daemonFactory("monitor-worker"));
        ticker = Executors.newSingleThreadScheduledExecutor(daemonFactory("monitor-scheduler"));
        int tick = 1, concurrency = 4;
        try {
            MonitorDomain.MonitorSettings s = store.settings();
            tick = Math.max(1, s.tickSeconds());
            concurrency = Math.max(1, s.maxConcurrency());
        } catch (Exception ignored) { /* defaults */ }
        global = new Semaphore(concurrency, true);
        ticker.scheduleAtFixedRate(this::tickSafely, 0, tick, TimeUnit.SECONDS);
    }

    @Override public void stop() {
        ScheduledExecutorService t; ExecutorService w;
        synchronized (this) {
            if (ticker == null && workers == null) return;
            stopping = true;
            t = ticker; w = workers; ticker = null; workers = null;
        }
        if (t != null) {
            t.shutdownNow();
            try { t.awaitTermination(5, TimeUnit.SECONDS); } // no tick may outlive stop()
            catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        }
        if (w != null) {
            w.shutdown();
            try {
                if (!w.awaitTermination(30, TimeUnit.SECONDS)) w.shutdownNow();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                w.shutdownNow();
            }
        }
        // Any straggler still running after a forced shutdown must not write
        // into state owned by a (possibly restarted) manager.
        synchronized (this) {
            if (ticker == null && workers == null) {
                for (Slot s : slots.values()) s.generation++;
            }
        }
    }

    private static java.util.concurrent.ThreadFactory daemonFactory(String name) {
        return r -> {
            Thread th = new Thread(r, name);
            th.setDaemon(true);
            return th;
        };
    }

    private void tickSafely() {
        try { tick(); } catch (Exception ignored) { /* scheduler must survive bad state */ }
    }

    private void tick() throws IOException {
        Instant now = nowSupplier.get();
        MonitorDomain.MonitorSettings settings = store.settings();
        if (now.minusSeconds(3600).isAfter(lastPrune)) { store.prune(now, settings); lastPrune = now; }
        Map<String, MonitorDomain.MonitorState> states = store.states(); // one read for all monitors
        for (MonitorDomain.MonitorConfig cfg : store.list()) {
            if (!cfg.enabled()) continue;
            MonitorDomain.MonitorState st = states.get(cfg.id());
            if (st == null || st.health() == MonitorDomain.Health.PAUSED) continue;
            if (st.nextRunAt() == null || !st.nextRunAt().isAfter(now)) submit(cfg.id());
        }
    }

    // —— CRUD (each mutation is atomic w.r.t. other mutations and completions) ——

    @Override public MonitorDomain.MonitorConfig create(MonitorDomain.MonitorConfig config) throws IOException {
        Slot slot = slotFor(config.id());
        slot.lock.lock();
        try {
            requireRequestExists(config.requestId());
            MonitorDomain.MonitorConfig saved = store.save(config);
            slot.generation++;
            if (saved.enabled()) {
                store.updateState(saved.id(), new MonitorDomain.MonitorState(MonitorDomain.Health.PENDING, 0, null, nowSupplier.get(), null));
            }
            return saved;
        } finally { slot.lock.unlock(); }
    }

    @Override public MonitorDomain.MonitorConfig update(String id, MonitorDomain.MonitorConfig config) throws IOException {
        Slot slot = slotFor(id);
        slot.lock.lock();
        try {
            if (store.find(id) == null) throw new IllegalArgumentException("Monitor não encontrado.");
            MonitorDomain.MonitorConfig replacement = new MonitorDomain.MonitorConfig(
                    id, config.name(), config.requestId(), config.intervalSeconds(), config.timeoutSeconds(),
                    config.expectedStatuses(), config.maxResponseMs(), config.failureThreshold(),
                    config.jsonPath(), config.expectedValue(), config.environmentId(), config.enabled());
            requireRequestExists(replacement.requestId());
            MonitorDomain.MonitorConfig saved = store.save(replacement);
            slot.generation++;
            MonitorDomain.MonitorState cur = store.state(id);
            Instant next = saved.enabled() ? nowSupplier.get() : null;
            MonitorDomain.Health health = saved.enabled() ? (cur == null ? MonitorDomain.Health.PENDING : cur.health())
                    : MonitorDomain.Health.PAUSED;
            store.updateState(id, new MonitorDomain.MonitorState(health,
                    saved.enabled() && cur != null ? cur.consecutiveFailures() : 0,
                    cur == null ? null : cur.lastRunAt(), next,
                    cur == null ? null : cur.lastSuccessAt()));
            return saved;
        } finally { slot.lock.unlock(); }
    }

    @Override public void delete(String id) throws IOException {
        Slot slot = slotFor(id);
        slot.lock.lock();
        try {
            if (store.find(id) == null) throw new IllegalArgumentException("Monitor não encontrado.");
            slot.generation++;
            slot.valid = false;
            store.delete(id);
        } finally {
            slots.remove(id, slot);
            slot.lock.unlock();
        }
    }

    @Override public MonitorDomain.MonitorConfig pause(String id) throws IOException {
        Slot slot = slotFor(id);
        slot.lock.lock();
        try {
            MonitorDomain.MonitorConfig cfg = store.find(id);
            if (cfg == null) throw new IllegalArgumentException("Monitor não encontrado.");
            slot.generation++;
            MonitorDomain.MonitorState cur = store.state(id);
            store.updateState(id, new MonitorDomain.MonitorState(MonitorDomain.Health.PAUSED,
                    cur == null ? 0 : cur.consecutiveFailures(),
                    cur == null ? null : cur.lastRunAt(), null,
                    cur == null ? null : cur.lastSuccessAt()));
            return store.save(cfg.withEnabled(false));
        } finally { slot.lock.unlock(); }
    }

    @Override public MonitorDomain.MonitorConfig resume(String id) throws IOException {
        Slot slot = slotFor(id);
        slot.lock.lock();
        try {
            MonitorDomain.MonitorConfig cfg = store.find(id);
            if (cfg == null) throw new IllegalArgumentException("Monitor não encontrado.");
            slot.generation++;
            MonitorDomain.MonitorState cur = store.state(id);
            store.updateState(id, new MonitorDomain.MonitorState(MonitorDomain.Health.PENDING, 0,
                    cur == null ? null : cur.lastRunAt(), nowSupplier.get(),
                    cur == null ? null : cur.lastSuccessAt()));
            return store.save(cfg.withEnabled(true));
        } finally { slot.lock.unlock(); }
    }

    private void requireRequestExists(String requestId) throws IOException {
        Map<String, Object> col = collection.load();
        if (col.get("items") instanceof List<?> items) {
            for (Object it : items) {
                if (it instanceof Map<?, ?> m && requestId.equals(String.valueOf(m.get("id")))) return;
            }
        }
        throw new IllegalArgumentException("Requisição '" + requestId + "' não existe na collection.");
    }

    // —— execution ——

    @Override public boolean runNow(String id) {
        try {
            MonitorDomain.MonitorConfig cfg = store.find(id);
            if (cfg == null || !cfg.enabled()) return false;
            return submit(id);
        } catch (Exception e) {
            return false;
        }
    }

    @Override public boolean isRunning(String id) { return running.contains(id); }

    private boolean submit(String id) {
        if (!running.add(id)) return false; // per-monitor overlap guard (scheduled + manual)
        Slot slot = slotFor(id);
        if (!slot.valid) { running.remove(id); return false; }
        ExecutorService w = workers;
        if (w == null || w.isShutdown() || stopping) { running.remove(id); return false; }
        inFlight.incrementAndGet();
        long gen = slot.generation;
        try {
            w.execute(() -> execute(id, slot, gen));
        } catch (RuntimeException e) {
            running.remove(id);
            inFlight.decrementAndGet();
            return false;
        }
        return true;
    }

    private void execute(String id, Slot slot, long genAtSubmit) {
        try {
            if (stopping || !slot.valid || slot.generation != genAtSubmit) return;
            MonitorDomain.MonitorConfig cfg;
            try { cfg = store.find(id); } catch (Exception e) { return; }
            if (cfg == null || !cfg.enabled()) return;

            HttpModels.HttpResponse res;
            MonitorEvaluator.Evaluation eval;
            try {
                res = executeRequest(cfg);
                eval = new MonitorEvaluator(this::parseJson).evaluate(cfg, res);
            } catch (Exception e) {
                // executeRequest sanitizes transport/build failures itself; this
                // is only a last resort for unexpected errors.
                res = new HttpModels.HttpResponse(0, "", List.of(), null, false, null, 0,
                        MonitorDomain.sanitizeError(e.getMessage(), List.of()));
                eval = new MonitorEvaluator(this::parseJson).evaluate(cfg, res);
            }

            // Final write under the monitor's lock: re-check generation/validity
            // here so a pause/edit/delete that landed after the request cannot
            // be overwritten, even if it happened after the first check.
            slot.lock.lock();
            try {
                if (!slot.valid || slot.generation != genAtSubmit) return;
                MonitorDomain.MonitorState cur = store.state(id);
                if (cur == null || cur.health() == MonitorDomain.Health.PAUSED) return;
                Instant finished = nowSupplier.get();
                MonitorDomain.MonitorState next = cur.after(eval.outcome(), cfg.failureThreshold(), finished);
                next = new MonitorDomain.MonitorState(next.health(), next.consecutiveFailures(),
                        finished, finished.plusSeconds(cfg.intervalSeconds()), next.lastSuccessAt());
                MonitorDomain.MonitorRun run = new MonitorDomain.MonitorRun(
                        UUID.randomUUID().toString(), finished, res.status(), res.elapsedMs(),
                        eval.outcome(), eval.validationDetail(), eval.error());
                store.recordRun(id, next, run, store.settings());
            } catch (Exception ignored) {
                // persistence failure: drop the run rather than corrupt state
            } finally {
                slot.lock.unlock();
            }
        } finally {
            running.remove(id);
            inFlight.decrementAndGet();
        }
    }

    private HttpModels.HttpResponse executeRequest(MonitorDomain.MonitorConfig cfg) throws IOException, InterruptedException {
        Map<String, Object> col = collection.load();
        Map<String, Object> item = null;
        if (col.get("items") instanceof List<?> items) {
            for (Object it : items) {
                if (it instanceof Map<?, ?> m && cfg.requestId().equals(String.valueOf(m.get("id")))) {
                    item = (Map<String, Object>) m; break;
                }
            }
        }
        if (item == null) {
            return new HttpModels.HttpResponse(0, "", List.of(), null, false, null, 0,
                    "Requisição não encontrada na collection.");
        }
        List<String> secrets = MonitorEvaluator.secretValuesFor(item);
        try {
            String envId = cfg.environmentId() != null && !cfg.environmentId().isBlank()
                    ? cfg.environmentId() : ItemRequestBuilder.str(col.get("activeEnvironmentId"));
            Map<String, String> vars = ItemRequestBuilder.effectiveVars(col, envId, item);
            ItemRequestBuilder.Built built = ItemRequestBuilder.build(item, vars, envId,
                    "monitor_" + cfg.id() + "_" + UUID.randomUUID().toString().substring(0, 8));
            SendHttpRequestUseCase.SendCommand cmd = built.command();
            // The monitor's timeout takes precedence over the item's.
            cmd = new SendHttpRequestUseCase.SendCommand(cmd.method(), cmd.url(), cmd.headers(), cmd.body(),
                    cmd.followRedirects(), cfg.timeoutSeconds(), cmd.maxBytes(), cmd.mapWindowsHost(),
                    cmd.secretKeys(), cmd.oauthConnectionId(), cmd.requestId(), cmd.extracts(),
                    cmd.tls(), cmd.proxy(), cmd.aws(), cmd.cookieJarId(), cmd.files(), cmd.saveTo());
            // Global concurrency bound (only while actually sending). Capture the
            // semaphore once: releasing a different instance after saveSettings
            // swaps it would leak permits and break the bound.
            Semaphore g = global;
            boolean acquired = false;
            try {
                g.acquire(); acquired = true;
                SendHttpRequestUseCase.SendResult sr = send.execute(cmd);
                HttpModels.HttpResponse res = sr.response();
                if (res.error() != null && !res.error().isBlank()) {
                    return new HttpModels.HttpResponse(res.status(), res.statusText(), res.headers(), res.body(),
                            res.bodyBase64(), res.contentType(), res.elapsedMs(),
                            MonitorDomain.sanitizeError(res.error(), secrets));
                }
                return res;
            } finally {
                if (acquired) g.release();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw e;
        } catch (RuntimeException e) {
            // Executor/build failures may embed header/credential material:
            // never let them reach history unsanitized.
            return new HttpModels.HttpResponse(0, "", List.of(), null, false, null, 0,
                    MonitorDomain.sanitizeError(e.getMessage(), secrets));
        }
    }

    private Object parseJson(String text) {
        if (json == null) return null;
        return JsonPort.safeParse(json, text);
    }

    /** Test/observability hook: waits until no run is in flight. */
    boolean awaitIdle(long timeout, TimeUnit unit) throws InterruptedException {
        long deadline = System.nanoTime() + unit.toNanos(timeout);
        while (inFlight.get() > 0 && System.nanoTime() < deadline) Thread.sleep(10);
        return inFlight.get() == 0;
    }

    // —— reporting ——

    @Override public List<MonitorDomain.MonitorConfig> list() throws IOException { return store.list(); }
    @Override public MonitorDomain.MonitorState state(String id) throws IOException { return store.state(id); }
    @Override public MonitorDomain.MonitorStats stats(String id) throws IOException {
        List<MonitorDomain.MonitorRun> runs = store.history(id, 10000);
        java.util.Collections.reverse(runs); // history() returns newest-first; stats expects chronological
        return MonitorDomain.MonitorStats.compute(runs, nowSupplier.get());
    }
    @Override public List<MonitorDomain.MonitorRun> history(String id, int limit) throws IOException {
        return store.history(id, limit);
    }
    @Override public MonitorDomain.MonitorSettings settings() throws IOException { return store.settings(); }
    @Override public MonitorDomain.MonitorSettings saveSettings(MonitorDomain.MonitorSettings settings) throws IOException {
        store.saveSettings(settings);
        // In-flight sends release the instance they acquired; new sends use
        // the replacement. No permits are lost or duplicated.
        global = new Semaphore(settings.maxConcurrency(), true);
        return settings;
    }
}
