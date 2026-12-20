package ponto.tools.http.application.usecase;

import ponto.tools.http.application.port.in.GetMonitorsQuery;
import ponto.tools.http.application.port.in.ManageMonitorsUseCase;
import ponto.tools.http.application.port.in.MonitorNotFoundException;
import ponto.tools.http.application.port.in.SendHttpRequestUseCase;
import ponto.tools.http.application.port.out.CollectionStorePort;
import ponto.tools.http.application.port.out.JsonPort;
import ponto.tools.http.application.port.out.MonitorStorePort;
import ponto.tools.http.domain.HttpModels;
import ponto.tools.http.domain.MonitorModels;
import ponto.tools.http.domain.MonitorModels.Monitor;
import ponto.tools.http.domain.MonitorModels.MonitorConfig;
import ponto.tools.http.domain.MonitorModels.MonitorIncident;
import ponto.tools.http.domain.MonitorModels.MonitorRun;
import ponto.tools.http.domain.MonitorModels.MonitorRuntime;
import ponto.tools.http.domain.MonitorModels.MonitorState;
import ponto.tools.http.domain.MonitorRules;
import ponto.tools.http.domain.MonitorSanitize;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * The availability-monitoring engine: the scheduler, the run executor and the
 * state machine, all in the application layer.
 *
 * <p>Concurrency model (requirements 7-11):
 * <ul>
 *   <li>A single ticker thread wakes every second and submits due monitors to
 *       a bounded worker pool ({@code settings.concurrency()}) — different
 *       monitors run concurrently, the same one never overlaps.</li>
 *   <li>The {@code running} flag is set under the engine lock at submit time,
 *       so a scheduled run and a manual run can never both start.</li>
 *   <li>Every monitor carries a generation counter, bumped on pause/resume/
 *       delete/update. A run that finishes after its generation was bumped is
 *       discarded: stale results can never overwrite current state.</li>
 *   <li>Pause/delete cancel the in-flight HTTP request through
 *       {@link SendHttpRequestUseCase#cancel(String)} — no orphan resources.</li>
 *   <li>{@link #close()} cancels in-flight runs, drains the pool with a grace
 *       period and persists once more (graceful shutdown, requirement 11).</li>
 * </ul>
 *
 * <p>The engine keeps working with the browser closed because it lives in the
 * point-tools process, not in the web UI.
 */
public final class MonitorEngine implements ManageMonitorsUseCase, GetMonitorsQuery {

    /** Tunables; overridable for tests. Defaults come from env when present. */
    public record Settings(int concurrency, int historyLimit, int historyDays, int minIntervalSeconds) {
        public static Settings fromEnv() {
            return new Settings(
                    intEnv("PONTO_MONITORS_CONCURRENCY", 4, 1, 64),
                    intEnv("PONTO_MONITORS_HISTORY_LIMIT", 5000, 10, 100_000),
                    intEnv("PONTO_MONITORS_HISTORY_DAYS", 7, 1, 365),
                    intEnv("PONTO_MONITORS_MIN_INTERVAL", 5, 1, 3600));
        }

        private static int intEnv(String key, int d, int min, int max) {
            String v = System.getenv(key);
            if (v == null || v.isBlank()) return d;
            try {
                return Math.max(min, Math.min(max, Integer.parseInt(v.trim())));
            } catch (NumberFormatException e) {
                return d;
            }
        }
    }

    /** Stats window for the 24h availability/latency indicators. */
    public static final long STATS_WINDOW_MS = 24L * 60 * 60 * 1000;
    private static final int MAX_INCIDENTS = 200;
    private static final long TICK_MS = 1000;
    private static final long SHUTDOWN_GRACE_MS = 5000;

    private final MonitorStorePort store;
    private final CollectionStorePort collections;
    private final SendHttpRequestUseCase send;
    private final JsonPort json;
    private final Settings settings;

    private final Object lock = new Object();
    private final Map<String, Monitor> monitors = new LinkedHashMap<>();
    private final Map<String, Long> generations = new LinkedHashMap<>();
    private final AtomicInteger workerSeq = new AtomicInteger();

    private volatile boolean started = false;
    private volatile Thread ticker;
    private volatile ThreadPoolExecutor workers;

    public MonitorEngine(MonitorStorePort store, CollectionStorePort collections,
                         SendHttpRequestUseCase send, JsonPort json, Settings settings) {
        this.store = store;
        this.collections = collections;
        this.send = send;
        this.json = json;
        this.settings = settings;
    }

    // ------------------------------------------------------------------
    // lifecycle
    // ------------------------------------------------------------------

    /** Loads persisted monitors (or seeds none) and starts the scheduler. */
    public void start() {
        synchronized (lock) {
            if (started) return;
            started = true;
            long now = System.currentTimeMillis();
            for (Map<String, Object> raw : store.loadMonitors()) {
                Monitor m = MonitorCodec.fromMap(raw);
                if (m.config.id() == null || m.config.id().isBlank()) continue;
                MonitorRuntime rt = m.runtime;
                if (rt.state != MonitorState.PAUSED) {
                    // Requirement 19: missed runs are not backfilled — the
                    // monitor runs once on the first tick, then on cadence.
                    rt.nextRunAt = rt.lastRunAt == null ? now : Math.max(now, rt.lastRunAt + m.config.intervalSeconds() * 1000L);
                } else {
                    rt.nextRunAt = null;
                }
                prune(m, now);
                monitors.put(m.config.id(), m);
                generations.put(m.config.id(), 1L);
            }
            persistLocked();
        }
        workers = new ThreadPoolExecutor(settings.concurrency(), settings.concurrency(),
                0L, TimeUnit.MILLISECONDS, new LinkedBlockingQueue<>(),
                r -> {
                    Thread t = new Thread(r, "monitor-worker-" + workerSeq.incrementAndGet());
                    t.setDaemon(true);
                    return t;
                });
        ticker = new Thread(this::tickLoop, "monitor-ticker");
        ticker.setDaemon(true);
        ticker.start();
    }

    /** Graceful shutdown: cancel in-flight runs, drain workers, persist. */
    public void close() {
        List<String> inFlight = new ArrayList<>();
        synchronized (lock) {
            if (!started) return;
            started = false;
            for (Monitor m : monitors.values()) {
                if (m.activeRequestId != null) inFlight.add(m.activeRequestId);
            }
            persistLocked();
        }
        for (String rid : inFlight) {
            try {
                send.cancel(rid);
            } catch (RuntimeException ignored) { }
        }
        if (ticker != null) {
            ticker.interrupt();
            ticker = null;
        }
        if (workers != null) {
            workers.shutdown();
            try {
                if (!workers.awaitTermination(SHUTDOWN_GRACE_MS, TimeUnit.MILLISECONDS)) {
                    workers.shutdownNow();
                }
            } catch (InterruptedException e) {
                workers.shutdownNow();
                Thread.currentThread().interrupt();
            }
            workers = null;
        }
    }

    private void tickLoop() {
        while (!Thread.currentThread().isInterrupted() && started) {
            try {
                Thread.sleep(TICK_MS);
            } catch (InterruptedException e) {
                return;
            }
            try {
                tick();
            } catch (RuntimeException ignored) {
                // a broken tick must never kill the scheduler
            }
        }
    }

    /** One scheduler pass: submit every due, non-paused, non-running monitor. */
    void tick() {
        List<String> dueIds = new ArrayList<>();
        List<Runnable> due = new ArrayList<>();
        synchronized (lock) {
            if (!started) return;
            long now = System.currentTimeMillis();
            for (Monitor m : monitors.values()) {
                if (m.running) continue;
                if (m.runtime.state == MonitorState.PAUSED) continue;
                Long next = m.runtime.nextRunAt;
                if (next == null || next <= now) {
                    m.running = true; // reserve the slot under the lock
                    long gen = generations.getOrDefault(m.config.id(), 1L);
                    String id = m.config.id();
                    dueIds.add(id);
                    due.add(() -> workers.execute(() -> execute(id, gen)));
                }
            }
        }
        for (int i = 0; i < due.size(); i++) {
            try {
                due.get(i).run();
            } catch (RuntimeException e) {
                // Pool rejected the task (shutdown race). Release the reservation
                // so the monitor is not stuck as "running" forever — otherwise it
                // would never be scheduled again until a restart.
                String id = dueIds.get(i);
                synchronized (lock) {
                    Monitor m = monitors.get(id);
                    if (m != null) m.running = false;
                }
            }
        }
    }

    // ------------------------------------------------------------------
    // run execution
    // ------------------------------------------------------------------

    private void execute(String id, long generation) {
        Monitor m;
        MonitorConfig cfg;
        String requestId = "mon_" + id.replaceAll("[^A-Za-z0-9_-]", "_") + "_" + generation;
        synchronized (lock) {
            m = monitors.get(id);
            if (m == null) return; // deleted between submit and run
            // Revalidate under the lock: with a bounded pool a task can wait in
            // the queue, and the monitor may have been paused/updated/deleted —
            // or the engine shut down — before this task got a worker. Firing
            // here would produce an orphan request (cancel is a no-op before the
            // request starts) and burn a run whose result is discarded anyway.
            if (!started || m.runtime.state == MonitorState.PAUSED
                    || generations.getOrDefault(id, 1L) != generation) {
                m.running = false; // release the slot; the mutation drives the next run
                return;
            }
            m.activeRequestId = requestId;
            cfg = m.config; // always the freshest config
        }
        MonitorRun run;
        try {
            Map<String, Object> collection = collections.load();
            Map<String, String> vars = varsFrom(collection);
            String envId = collection.get("activeEnvironmentId") == null ? null : String.valueOf(collection.get("activeEnvironmentId"));
            String cookieJarId = envId != null && !envId.isBlank() ? "env:" + envId : null;
            String connectionKey = cfg.sourceItemId() != null && !cfg.sourceItemId().isBlank()
                    ? "req_" + cfg.sourceItemId()
                    : "mon_" + cfg.id();
            SendHttpRequestUseCase.SendCommand cmd = ItemRequestFactory.toCommand(
                    cfg.request(), vars, requestId, cookieJarId, connectionKey,
                    cfg.timeoutSeconds(), null, null);
            SendHttpRequestUseCase.SendResult sr = send.execute(cmd);
            run = evaluate(cfg, sr.response());
        } catch (Exception e) {
            run = new MonitorRun(System.currentTimeMillis(), null, 0L, false, false, "error",
                    MonitorSanitize.sanitize(e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()));
        }
        commit(id, generation, run);
    }

    /** Turns an HTTP response into a monitor run record. */
    MonitorRun evaluate(MonitorConfig cfg, HttpModels.HttpResponse res) {
        long now = System.currentTimeMillis();
        Integer status = res.status() > 0 ? res.status() : null;
        boolean statusOk = res.error() == null && res.status() == cfg.expectedStatus();
        String validation = "skip";
        boolean validationOk = true;
        if (statusOk && cfg.jsonPath() != null && !cfg.jsonPath().isBlank()) {
            Object parsed = JsonPort.safeParse(json, res.body());
            validationOk = MonitorRules.jsonMatches(parsed, cfg.jsonPath(), cfg.jsonExpect());
            validation = validationOk ? "pass" : "fail";
        }
        boolean ok = statusOk && validationOk;
        boolean slow = ok && cfg.maxResponseMs() > 0 && res.elapsedMs() > cfg.maxResponseMs();
        String error = null;
        if (!ok) {
            if (res.error() != null) {
                error = MonitorSanitize.sanitize(res.error());
            } else if (!statusOk) {
                error = "HTTP " + res.status() + " (esperado " + cfg.expectedStatus() + ")";
            } else {
                error = "validação JSON falhou" + (cfg.jsonPath() == null ? "" : " em '" + cfg.jsonPath() + "'");
            }
        }
        return new MonitorRun(now, status, Math.max(0, res.elapsedMs()), ok, slow, validation, error);
    }

    /** Commits a finished run unless it was invalidated mid-flight. */
    private void commit(String id, long generation, MonitorRun run) {
        synchronized (lock) {
            Monitor m = monitors.get(id);
            if (m == null) return; // deleted mid-run: discard, no orphan state
            m.running = false;
            m.activeRequestId = null;
            if (generations.getOrDefault(id, 0L) != generation) return; // paused/resumed/updated/deleted mid-run
            if (m.runtime.state == MonitorState.PAUSED) return;        // belt & braces
            long now = System.currentTimeMillis();
            MonitorRuntime rt = m.runtime;
            rt.lastRunAt = now;
            if (run.ok()) {
                rt.consecutiveFailures = 0;
            } else {
                rt.consecutiveFailures++;
            }
            MonitorState prev = rt.state;
            MonitorState next = MonitorRules.afterRun(prev, run.ok(), run.slow(),
                    rt.consecutiveFailures, m.config.failureThreshold());
            rt.state = next;
            if (next == MonitorState.DOWN && prev != MonitorState.DOWN) {
                rt.incidents.add(new MonitorIncident(now, null, run.error()));
            } else if (prev == MonitorState.DOWN && next != MonitorState.DOWN) {
                closeOpenIncident(rt, now);
            }
            while (rt.incidents.size() > MAX_INCIDENTS) rt.incidents.remove(0);
            rt.history.add(run);
            rt.nextRunAt = now + m.config.intervalSeconds() * 1000L;
            prune(m, now);
            persistLocked();
        }
    }

    private void closeOpenIncident(MonitorRuntime rt, long now) {
        for (int i = rt.incidents.size() - 1; i >= 0; i--) {
            MonitorIncident inc = rt.incidents.get(i);
            if (inc.endedAt() == null) {
                rt.incidents.set(i, new MonitorIncident(inc.startedAt(), now, inc.reason()));
                return;
            }
        }
    }

    /** Retention: bounded count and bounded age (requirement 12). */
    private void prune(Monitor m, long now) {
        MonitorRuntime rt = m.runtime;
        long cutoff = now - settings.historyDays() * 24L * 60 * 60 * 1000;
        while (!rt.history.isEmpty() && rt.history.get(0).at() < cutoff) rt.history.remove(0);
        while (rt.history.size() > settings.historyLimit()) rt.history.remove(0);
        while (rt.incidents.size() > MAX_INCIDENTS) rt.incidents.remove(0);
    }

    // ------------------------------------------------------------------
    // ManageMonitorsUseCase
    // ------------------------------------------------------------------

    @Override
    public Map<String, Object> create(MonitorInput in) {
        MonitorConfig cfg = buildConfig(null, in, System.currentTimeMillis());
        Monitor m = new Monitor(cfg);
        m.runtime.state = MonitorState.PENDING;
        m.runtime.nextRunAt = System.currentTimeMillis();
        synchronized (lock) {
            requireStarted();
            monitors.put(cfg.id(), m);
            generations.put(cfg.id(), 1L);
            persistLocked();
        }
        return view(m);
    }

    @Override
    public Map<String, Object> update(String id, MonitorInput in) {
        synchronized (lock) {
            Monitor m = require(id);
            MonitorConfig cfg = buildConfig(id, in, m.config.createdAt());
            bump(id); // in-flight result (if any) is discarded; new config applies next run
            m.config = cfg;
            persistLocked();
            return view(m);
        }
    }

    @Override
    public void delete(String id) {
        String requestId;
        synchronized (lock) {
            Monitor m = require(id);
            requestId = m.activeRequestId;
            bump(id);
            monitors.remove(id);
            persistLocked();
        }
        cancel(requestId);
    }

    @Override
    public void pause(String id) {
        String requestId;
        synchronized (lock) {
            Monitor m = require(id);
            if (m.runtime.state == MonitorState.PAUSED) return;
            requestId = m.activeRequestId;
            bump(id); // discard any in-flight result
            m.runtime.resumeState = m.runtime.state;
            m.runtime.state = MonitorState.PAUSED;
            m.runtime.nextRunAt = null;
            persistLocked();
        }
        cancel(requestId);
    }

    @Override
    public void resume(String id) {
        synchronized (lock) {
            Monitor m = require(id);
            if (m.runtime.state != MonitorState.PAUSED) return;
            MonitorState back = m.runtime.resumeState != null ? m.runtime.resumeState : MonitorState.PENDING;
            m.runtime.resumeState = null;
            m.runtime.state = back;
            long now = System.currentTimeMillis();
            m.runtime.nextRunAt = m.runtime.lastRunAt == null
                    ? now
                    : Math.max(now, m.runtime.lastRunAt + m.config.intervalSeconds() * 1000L);
            persistLocked();
        }
    }

    @Override
    public void runNow(String id) {
        long generation;
        synchronized (lock) {
            Monitor m = require(id);
            if (m.running) throw new IllegalStateException("Monitor já está em execução.");
            if (m.runtime.state == MonitorState.PAUSED) throw new IllegalStateException("Monitor pausado — retome para executar.");
            m.running = true;
            generation = generations.getOrDefault(id, 1L);
        }
        try {
            workers.execute(() -> execute(id, generation));
        } catch (RuntimeException e) {
            synchronized (lock) {
                Monitor m = monitors.get(id);
                if (m != null) m.running = false;
            }
            throw new IllegalStateException("Agendador de monitores encerrado.", e);
        }
    }

    // ------------------------------------------------------------------
    // GetMonitorsQuery
    // ------------------------------------------------------------------

    @Override
    public List<Map<String, Object>> list() {
        synchronized (lock) {
            long now = System.currentTimeMillis();
            List<Map<String, Object>> out = new ArrayList<>();
            for (Monitor m : monitors.values()) out.add(view(m, now));
            out.sort(Comparator.comparing(v -> String.valueOf(v.get("name")), String.CASE_INSENSITIVE_ORDER));
            return out;
        }
    }

    @Override
    public Map<String, Object> get(String id) {
        synchronized (lock) {
            return view(require(id));
        }
    }

    @Override
    public List<Map<String, Object>> history(String id, int limit) {
        synchronized (lock) {
            Monitor m = require(id);
            List<MonitorRun> h = m.runtime.history;
            int n = Math.max(0, Math.min(limit <= 0 ? h.size() : limit, h.size()));
            List<Map<String, Object>> out = new ArrayList<>(n);
            for (int i = h.size() - 1; i >= h.size() - n; i--) out.add(MonitorCodec.runMap(h.get(i)));
            return out;
        }
    }

    @Override
    public List<Map<String, Object>> incidents(String id) {
        synchronized (lock) {
            Monitor m = require(id);
            List<MonitorIncident> inc = m.runtime.incidents;
            List<Map<String, Object>> out = new ArrayList<>(inc.size());
            for (int i = inc.size() - 1; i >= 0; i--) out.add(MonitorCodec.incidentMap(inc.get(i)));
            return out;
        }
    }

    // ------------------------------------------------------------------
    // internals
    // ------------------------------------------------------------------

    private Map<String, Object> view(Monitor m) {
        return view(m, System.currentTimeMillis());
    }

    private Map<String, Object> view(Monitor m, long now) {
        MonitorModels.MonitorStats stats = MonitorRules.stats(m.runtime.history, now, STATS_WINDOW_MS);
        return MonitorCodec.toView(m, stats, now);
    }

    private Monitor require(String id) {
        Monitor m = id == null ? null : monitors.get(id);
        if (m == null) throw new MonitorNotFoundException(String.valueOf(id));
        return m;
    }

    private void requireStarted() {
        if (!started) throw new IllegalStateException("Agendador de monitores não iniciado.");
    }

    /** Invalidates in-flight runs and future commits for this monitor. */
    private void bump(String id) {
        generations.merge(id, 1L, Long::sum);
    }

    private void cancel(String requestId) {
        if (requestId == null) return;
        try {
            send.cancel(requestId);
        } catch (RuntimeException ignored) { }
    }

    private MonitorConfig buildConfig(String id, MonitorInput in, long createdAt) {
        if (in == null) throw new IllegalArgumentException("Dados do monitor ausentes.");
        String name = in.name() == null ? "" : in.name().trim();
        if (name.isEmpty()) throw new IllegalArgumentException("Nome é obrigatório.");
        if (name.length() > 120) throw new IllegalArgumentException("Nome deve ter no máximo 120 caracteres.");

        Map<String, Object> request = snapshotRequest(in);

        int interval = in.intervalSeconds() == null ? 60 : in.intervalSeconds();
        int minInterval = Math.max(1, settings.minIntervalSeconds());
        if (interval < minInterval || interval > 86_400) {
            throw new IllegalArgumentException("Intervalo deve estar entre " + minInterval + " e 86400 segundos.");
        }
        int timeout = in.timeoutSeconds() == null
                ? (request.get("timeoutSeconds") instanceof Number n ? n.intValue() : 30)
                : in.timeoutSeconds();
        if (timeout < 1 || timeout > 300) throw new IllegalArgumentException("Timeout deve estar entre 1 e 300 segundos.");
        int expected = in.expectedStatus() == null ? 200 : in.expectedStatus();
        if (expected < 100 || expected > 599) throw new IllegalArgumentException("Status esperado deve estar entre 100 e 599.");
        long maxMs = in.maxResponseMs() == null ? 5000L : in.maxResponseMs();
        if (maxMs < 1 || maxMs > 600_000) throw new IllegalArgumentException("Tempo máximo de resposta deve estar entre 1 ms e 600000 ms.");
        int threshold = in.failureThreshold() == null ? 3 : in.failureThreshold();
        if (threshold < 1 || threshold > 50) throw new IllegalArgumentException("Falhas consecutivas deve estar entre 1 e 50.");
        String jsonPath = in.jsonPath() == null || in.jsonPath().isBlank() ? null : in.jsonPath().trim();
        String jsonExpect = in.jsonExpect() == null || in.jsonExpect().isBlank() ? null : in.jsonExpect().trim();

        String monitorId = id != null ? id : "mon_" + java.util.UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        return new MonitorConfig(monitorId, name,
                in.sourceItemId() == null || in.sourceItemId().isBlank() ? null : in.sourceItemId().trim(),
                request, interval, timeout, expected, maxMs, threshold, jsonPath, jsonExpect, createdAt);
    }

    /**
     * The monitor request: a deep-ish copy of the collection item when created
     * from an existing request, or the explicit manual request map. Snapshot
     * semantics — later edits to the original item do not change the monitor.
     */
    private Map<String, Object> snapshotRequest(MonitorInput in) {
        if (in.sourceItemId() != null && !in.sourceItemId().isBlank()) {
            Map<String, Object> collection;
            try {
                collection = collections.load();
            } catch (java.io.IOException e) {
                throw new IllegalStateException("Falha ao ler a coleção: " + e.getMessage(), e);
            }
            for (Map<String, Object> item : ItemRequestFactory.asMaps(collection.get("items"))) {
                if (in.sourceItemId().equals(String.valueOf(item.get("id")))) {
                    return copyMap(item);
                }
            }
            throw new IllegalArgumentException("Requisito de origem não encontrado: " + in.sourceItemId());
        }
        Map<String, Object> req = in.request();
        if (req == null || req.isEmpty()) throw new IllegalArgumentException("Informe uma requisição (item da coleção ou URL manual).");
        String url = req.get("url") == null ? "" : String.valueOf(req.get("url")).trim();
        if (url.isEmpty()) throw new IllegalArgumentException("URL é obrigatória.");
        Map<String, Object> copy = copyMap(req);
        if (copy.get("method") == null || String.valueOf(copy.get("method")).isBlank()) copy.put("method", "GET");
        return copy;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> copyMap(Map<String, Object> src) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (Map.Entry<String, Object> e : src.entrySet()) {
            Object v = e.getValue();
            if (v instanceof Map<?, ?> mm) {
                out.put(e.getKey(), copyMap((Map<String, Object>) mm));
            } else if (v instanceof List<?> ll) {
                List<Object> cp = new ArrayList<>(ll.size());
                for (Object o : ll) cp.add(o instanceof Map<?, ?> om ? copyMap((Map<String, Object>) om) : o);
                out.put(e.getKey(), cp);
            } else {
                out.put(e.getKey(), v);
            }
        }
        return out;
    }

    /** Collection + active environment variables, exactly like the runner. */
    private Map<String, String> varsFrom(Map<String, Object> collection) {
        Map<String, String> vars = new LinkedHashMap<>();
        vars.putAll(ItemRequestFactory.asStrings(collection.get("collectionVariables")));
        String envId = collection.get("activeEnvironmentId") == null ? null : String.valueOf(collection.get("activeEnvironmentId"));
        for (Map<String, Object> e : ItemRequestFactory.asMaps(collection.get("environments"))) {
            if (envId != null && envId.equals(String.valueOf(e.get("id")))) {
                vars.putAll(ItemRequestFactory.asStrings(e.get("variables")));
                break;
            }
        }
        return vars;
    }

    private void persistLocked() {
        List<Map<String, Object>> all = new ArrayList<>(monitors.size());
        for (Monitor m : monitors.values()) all.add(MonitorCodec.toMap(m));
        try {
            store.saveMonitors(all);
        } catch (RuntimeException e) {
            // persistence failure must not crash the engine; surfaces on next save
            System.err.println("[monitors] falha ao persistir: " + e.getMessage());
        }
    }
}
