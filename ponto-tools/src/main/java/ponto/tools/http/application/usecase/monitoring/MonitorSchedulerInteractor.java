package ponto.tools.http.application.usecase.monitoring;

import ponto.tools.http.application.port.in.ManageMonitorsUseCase;
import ponto.tools.http.application.port.in.RunMonitorUseCase;
import ponto.tools.http.application.port.out.MonitorStorePort;
import ponto.tools.http.application.port.in.SendHttpRequestUseCase;
import ponto.tools.http.domain.MonitorModels;
import ponto.tools.http.domain.MonitorModels.MonitorConfig;
import ponto.tools.http.domain.MonitorModels.MonitorRun;
import ponto.tools.http.domain.MonitorModels.MonitorState;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;

/**
 * Backend availability scheduler. Runs monitors on a daemon tick loop plus a
 * bounded executor pool; the browser can be closed without affecting it.
 *
 * Guarantees:
 *  - A monitor never overlaps with itself (per-monitor running set).
 *  - Different monitors run in parallel, capped by the configurable global
 *    limit ({@code settings.maxConcurrent}).
 *  - Pause/delete during execution cancels the in-flight request and the stale
 *    result never overwrites current state.
 *  - Restart never erases configs/history and never duplicates runs:
 *    {@code nextRunAt} is persisted and a missed interval triggers a single
 *    catch-up run (never a cascade of missed runs).
 *  - History is pruned per monitor to {@code settings.historyLimit}.
 *  - All persisted error/detail text is sanitized (no tokens/passwords).
 *  - Graceful shutdown: stops scheduling, waits for in-flight runs.
 */
public final class MonitorSchedulerInteractor implements ManageMonitorsUseCase, RunMonitorUseCase {

    private static final long ONE_DAY_MS = 24L * 60L * 60L * 1000L;

    private final MonitorStorePort store;
    private final MonitorRequestRunner runner;
    private final SendHttpRequestUseCase send;
    private final LongSupplier clock;
    private final long tickMs;
    private final long gracefulShutdownMs;

    private final Object lock = new Object();
    private ExecutorService pool;
    private Thread tickThread;
    private final AtomicLong idCounter = new AtomicLong(0);

    private final Map<String, MonitorConfig> monitors = new LinkedHashMap<>();
    private final Map<String, List<MonitorRun>> history = new LinkedHashMap<>();
    private final Map<String, Long> configGenerations = new HashMap<>();
    private final Map<String, Long> pauseGenerations = new HashMap<>();
    private final Set<String> running = java.util.Collections.newSetFromMap(new ConcurrentHashMap<>());
    private final Map<String, String> activeRequests = new ConcurrentHashMap<>();

    private int maxConcurrent;
    private int historyLimit;
    private volatile boolean stopping = false;

    public MonitorSchedulerInteractor(MonitorStorePort store,
                                      MonitorRequestRunner runner,
                                      SendHttpRequestUseCase send) {
        this(store, runner, send, System::currentTimeMillis, 500L, 10_000L);
    }

    public MonitorSchedulerInteractor(MonitorStorePort store,
                                      MonitorRequestRunner runner,
                                      SendHttpRequestUseCase send,
                                      LongSupplier clock,
                                      long tickMs,
                                      long gracefulShutdownMs) {
        this.store = store;
        this.runner = runner;
        this.send = send;
        this.clock = clock;
        this.tickMs = tickMs;
        this.gracefulShutdownMs = gracefulShutdownMs;
        this.pool = Executors.newFixedThreadPool(MonitorModels.MAX_CONCURRENT_LIMIT, new ThreadFactory() {
            private final AtomicLong n = new AtomicLong(0);
            public Thread newThread(Runnable r) {
                Thread t = new Thread(r, "monitor-run-" + n.incrementAndGet());
                t.setDaemon(true);
                return t;
            }
        });
        // Load synchronously so views are never empty before start().
        synchronized (lock) { loadLocked(); }
    }

    // —— Lifecycle ——

    public synchronized void start() {
        if (!stopping && tickThread != null && tickThread.isAlive()) return;
        stopping = false;
        if (pool == null || pool.isShutdown()) {
            pool = Executors.newFixedThreadPool(MonitorModels.MAX_CONCURRENT_LIMIT, new ThreadFactory() {
                private final AtomicLong n = new AtomicLong(0);
                public Thread newThread(Runnable r) {
                    Thread t = new Thread(r, "monitor-run-" + n.incrementAndGet());
                    t.setDaemon(true);
                    return t;
                }
            });
        }
        tickThread = new Thread(this::tickLoop, "monitor-scheduler");
        tickThread.setDaemon(true);
        tickThread.start();
    }

    /** Graceful shutdown: stop scheduling, wait for in-flight runs (bounded). */
    public synchronized void stop() {
        if (stopping) return;
        stopping = true;
        if (tickThread != null) tickThread.interrupt();
        pool.shutdown();
        try {
            if (!pool.awaitTermination(gracefulShutdownMs, java.util.concurrent.TimeUnit.MILLISECONDS)) {
                pool.shutdownNow();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            pool.shutdownNow();
        }
    }

    // —— Scheduler loop ——

    private void tickLoop() {
        while (!stopping) {
            try {
                Thread.sleep(tickMs);
            } catch (InterruptedException e) {
                break;
            }
            try {
                scan();
            } catch (Exception ignored) {
                // never let the scheduler die
            }
        }
    }

    private void scan() {
        if (stopping) return;
        long now = clock.getAsLong();
        List<String> due = new ArrayList<>();
        synchronized (lock) {
            for (MonitorConfig m : monitors.values()) {
                if (m.state() == MonitorState.PAUSED) continue;
                if (running.contains(m.id())) continue;
                if (m.nextRunAt() > now) continue;
                due.add(m.id());
            }
        }
        for (String id : due) {
            launchRun(id);
        }
    }

    /** Returns true when a run was actually started (not queued). */
    private boolean launchRun(String id) {
        synchronized (lock) {
            if (stopping) return false;
            MonitorConfig m = monitors.get(id);
            if (m == null || m.state() == MonitorState.PAUSED) return false;
            if (running.contains(id)) return false;
            if (running.size() >= maxConcurrent) return false;
            running.add(id);
            activeRequests.put(id, "monitor_" + id);
            long configGen = configGenerations.getOrDefault(id, 0L);
            long pauseGen = pauseGenerations.getOrDefault(id, 0L);
            pool.execute(() -> executeMonitor(id, configGen, pauseGen));
            return true;
        }
    }

    private void executeMonitor(String id, long configGenAtStart, long pauseGenAtStart) {
        MonitorConfig monitor;
        synchronized (lock) { monitor = monitors.get(id); }
        if (monitor == null) {
            finishRun(id, null, null, configGenAtStart, pauseGenAtStart);
            return;
        }

        long start = clock.getAsLong();
        MonitorRequestRunner.MonitorExecution result;
        try {
            result = runner.run(monitor);
        } catch (Exception e) {
            String msg = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            result = new MonitorRequestRunner.MonitorExecution(0, 0, msg, null, null, null);
        }
        long end = clock.getAsLong();

        boolean ok = result.ok(monitor);
        String error = result.error() != null ? result.error() : null;
        if (error == null) {
            if (result.status() != monitor.expectedStatus()) {
                error = "Status " + result.status() + " (esperado " + monitor.expectedStatus() + ").";
            } else if (monitor.maxResponseMs() > 0 && result.elapsedMs() > monitor.maxResponseMs()) {
                error = "Tempo de resposta " + result.elapsedMs() + " ms (máx " + monitor.maxResponseMs() + " ms).";
            } else if (Boolean.FALSE.equals(result.validationOk())) {
                error = "Validação falhou: " + (result.validationDetail() == null ? "campo não validado" : result.validationDetail());
            }
        }
        String sanitizedError = MonitorModels.sanitize(error);
        String sanitizedValidationDetail = MonitorModels.sanitize(result.validationDetail());

        synchronized (lock) {
            activeRequests.remove(id);
            MonitorConfig current = monitors.get(id);
            if (current == null) {
                // Deleted during execution: discard everything (no orphan writes).
                running.remove(id);
                return;
            }
            if (configGenerations.getOrDefault(id, 0L) != configGenAtStart) {
                // Config changed during execution: discard the stale result.
                running.remove(id);
                return;
            }

            boolean pausedMidRun = pauseGenerations.getOrDefault(id, 0L) != pauseGenAtStart;

            int failures;
            MonitorState nextState;
            if (pausedMidRun) {
                // Keep the history entry but never touch health state. The recorded
                // stateAfter must reflect the monitor's actual current state (e.g.
                // HEALTHY after a pause->resume cycle, or PAUSED after a plain pause).
                failures = current.consecutiveFailures();
                nextState = current.state();
            } else {
                failures = ok ? 0 : current.consecutiveFailures() + 1;
                nextState = ok ? MonitorState.HEALTHY : (failures >= current.failureThreshold() ? MonitorState.DOWN : MonitorState.DEGRADED);
            }

            MonitorRun run = new MonitorRun(
                    start, result.status(), result.elapsedMs(), ok,
                    result.validationOk(), sanitizedValidationDetail, sanitizedError,
                    failures, nextState);

            history.computeIfAbsent(id, k -> new ArrayList<>()).add(run);
            pruneHistoryLocked(id);

            if (!pausedMidRun) {
                MonitorConfig updated = current.withState(
                        nextState, failures, end + current.intervalSeconds() * 1000L, start, end);
                monitors.put(id, updated);
            }
            persistLocked();
            running.remove(id);
        }
    }

    private void finishRun(String id, MonitorRequestRunner.MonitorExecution result, MonitorConfig monitor,
                           long configGenAtStart, long pauseGenAtStart) {
        synchronized (lock) {
            activeRequests.remove(id);
            running.remove(id);
        }
    }

    // —— History / pruning ——

    private void pruneHistoryLocked(String id) {
        List<MonitorRun> runs = history.get(id);
        if (runs == null) return;
        if (runs.size() > historyLimit) {
            history.put(id, new ArrayList<>(runs.subList(runs.size() - historyLimit, runs.size())));
        }
    }

    // —— Persistence ——

    @SuppressWarnings("unchecked")
    private void loadLocked() {
        try {
            Map<String, Object> data = store.load();
            monitors.clear();
            history.clear();
            configGenerations.clear();
            pauseGenerations.clear();
            running.clear();
            activeRequests.clear();

            Object settings = data.get("settings");
            if (settings instanceof Map) {
                Map<String, Object> s = (Map<String, Object>) settings;
                maxConcurrent = clampInt(s.get("maxConcurrent"), MonitorModels.DEFAULT_MAX_CONCURRENT, 1, MonitorModels.MAX_CONCURRENT_LIMIT);
                historyLimit = clampInt(s.get("historyLimit"), MonitorModels.DEFAULT_HISTORY_LIMIT, 50, MonitorModels.MAX_HISTORY_LIMIT);
            } else {
                maxConcurrent = MonitorModels.DEFAULT_MAX_CONCURRENT;
                historyLimit = MonitorModels.DEFAULT_HISTORY_LIMIT;
            }

            List<Map<String, Object>> monitorList = (List<Map<String, Object>>) (Object) (data.get("monitors") instanceof List ? data.get("monitors") : List.of());
            for (Map<String, Object> m : monitorList) {
                String mid = str(m.get("id"));
                if (mid == null || mid.isBlank()) continue;
                MonitorConfig cfg = new MonitorConfig(
                        mid,
                        str(m.get("name")),
                        str(m.get("itemId")),
                        str(m.get("environmentId")),
                        clampInt(m.get("intervalSeconds"), 30, MonitorModels.MIN_INTERVAL_SECONDS, MonitorModels.MAX_INTERVAL_SECONDS),
                        clampInt(m.get("timeoutSeconds"), 30, 1, MonitorModels.MAX_TIMEOUT_SECONDS),
                        clampInt(m.get("expectedStatus"), 200, 1, 599),
                        asLong(m.get("maxResponseMs")),
                        clampInt(m.get("failureThreshold"), 2, 1, 50),
                        str(m.get("jsonPath")),
                        str(m.get("jsonEquals")),
                        Boolean.TRUE.equals(m.get("validationEnabled")),
                        parseState(str(m.get("state"))),
                        clampInt(m.get("consecutiveFailures"), 0, 0, 1000),
                        asLong(m.get("nextRunAt")),
                        asLong(m.get("createdAt")),
                        asLong(m.get("updatedAt")),
                        asLong(m.get("lastRunAt")));
                monitors.put(mid, cfg);
                configGenerations.put(mid, 0L);
                pauseGenerations.put(mid, 0L);
            }

            List<Map<String, Object>> historyList = (List<Map<String, Object>>) (Object) (data.get("history") instanceof List ? data.get("history") : List.of());
            for (Map<String, Object> h : historyList) {
                String mid = str(h.get("monitorId"));
                if (mid == null || !monitors.containsKey(mid)) continue;
                MonitorRun run = new MonitorRun(
                        asLong(h.get("ts")),
                        clampInt(h.get("status"), 0, 0, 599),
                        asLong(h.get("elapsedMs")),
                        Boolean.TRUE.equals(h.get("ok")),
                        h.get("validationOk") == null ? null : Boolean.TRUE.equals(h.get("validationOk")),
                        str(h.get("validationDetail")),
                        str(h.get("error")),
                        clampInt(h.get("consecutiveFailuresAfter"), 0, 0, 1000),
                        parseState(str(h.get("stateAfter"))));
                history.computeIfAbsent(mid, k -> new ArrayList<>()).add(run);
            }
        } catch (Exception e) {
            // Never let a corrupt file prevent startup; start from an empty state.
            monitors.clear();
            history.clear();
            configGenerations.clear();
            pauseGenerations.clear();
            maxConcurrent = MonitorModels.DEFAULT_MAX_CONCURRENT;
            historyLimit = MonitorModels.DEFAULT_HISTORY_LIMIT;
        }
    }

    private void persistLocked() {
        try {
            Map<String, Object> data = new LinkedHashMap<>();
            List<Map<String, Object>> monitorList = new ArrayList<>();
            for (MonitorConfig m : monitors.values()) {
                Map<String, Object> mm = new LinkedHashMap<>();
                mm.put("id", m.id());
                mm.put("name", m.name());
                mm.put("itemId", m.itemId());
                mm.put("environmentId", m.environmentId());
                mm.put("intervalSeconds", m.intervalSeconds());
                mm.put("timeoutSeconds", m.timeoutSeconds());
                mm.put("expectedStatus", m.expectedStatus());
                mm.put("maxResponseMs", m.maxResponseMs());
                mm.put("failureThreshold", m.failureThreshold());
                mm.put("jsonPath", m.jsonPath());
                mm.put("jsonEquals", m.jsonEquals());
                mm.put("validationEnabled", m.validationEnabled());
                mm.put("state", m.state().name());
                mm.put("consecutiveFailures", m.consecutiveFailures());
                mm.put("nextRunAt", m.nextRunAt());
                mm.put("createdAt", m.createdAt());
                mm.put("updatedAt", m.updatedAt());
                mm.put("lastRunAt", m.lastRunAt());
                monitorList.add(mm);
            }
            List<Map<String, Object>> historyList = new ArrayList<>();
            for (Map.Entry<String, List<MonitorRun>> e : history.entrySet()) {
                for (MonitorRun r : e.getValue()) {
                    Map<String, Object> hm = new LinkedHashMap<>();
                    hm.put("monitorId", e.getKey());
                    hm.put("ts", r.ts());
                    hm.put("status", r.status());
                    hm.put("elapsedMs", r.elapsedMs());
                    hm.put("ok", r.ok());
                    hm.put("validationOk", r.validationOk());
                    hm.put("validationDetail", r.validationDetail());
                    hm.put("error", r.error());
                    hm.put("consecutiveFailuresAfter", r.consecutiveFailuresAfter());
                    hm.put("stateAfter", r.stateAfter() == null ? null : r.stateAfter().name());
                    historyList.add(hm);
                }
            }
            data.put("monitors", monitorList);
            data.put("history", historyList);
            data.put("settings", Map.of(
                    "maxConcurrent", maxConcurrent,
                    "historyLimit", historyLimit));
            store.save(data);
        } catch (IOException e) {
            // Persistence failure must never crash the scheduler; the in-memory
            // state remains authoritative until the next successful save.
        }
    }

    // —— Inbound ports ——

    @Override
    public List<Map<String, Object>> list() {
        synchronized (lock) {
            List<Map<String, Object>> out = new ArrayList<>();
            for (MonitorConfig m : monitors.values()) out.add(viewOf(m));
            return out;
        }
    }

    @Override
    public Map<String, Object> get(String id) {
        synchronized (lock) {
            MonitorConfig m = monitors.get(id);
            return m == null ? null : viewOf(m);
        }
    }

    @Override
    public Map<String, Object> create(MonitorCommand cmd) {
        String name = requireName(cmd == null ? null : cmd.name());
        String itemId = cmd == null ? null : cmd.itemId();
        if (itemId == null || itemId.isBlank()) throw new IllegalArgumentException("itemId é obrigatório.");
        int interval = cmd.intervalSeconds();
        if (interval < MonitorModels.MIN_INTERVAL_SECONDS || interval > MonitorModels.MAX_INTERVAL_SECONDS)
            throw new IllegalArgumentException("intervalSeconds deve estar entre " + MonitorModels.MIN_INTERVAL_SECONDS + " e " + MonitorModels.MAX_INTERVAL_SECONDS + ".");
        int timeout = cmd.timeoutSeconds();
        if (timeout < 1 || timeout > MonitorModels.MAX_TIMEOUT_SECONDS)
            throw new IllegalArgumentException("timeoutSeconds deve estar entre 1 e " + MonitorModels.MAX_TIMEOUT_SECONDS + ".");
        if (cmd.expectedStatus() < 1 || cmd.expectedStatus() > 599)
            throw new IllegalArgumentException("expectedStatus deve estar entre 1 e 599.");
        if (cmd.maxResponseMs() < 0) throw new IllegalArgumentException("maxResponseMs não pode ser negativo.");
        if (cmd.failureThreshold() < 1 || cmd.failureThreshold() > 50)
            throw new IllegalArgumentException("failureThreshold deve estar entre 1 e 50.");
        boolean validation = cmd.validationEnabled();
        String jsonPath = cmd.jsonPath() == null ? "" : cmd.jsonPath().trim();
        if (validation && jsonPath.isBlank()) throw new IllegalArgumentException("jsonPath é obrigatório quando a validação JSON está ativa.");

        // The referenced request must exist.
        if (!itemExists(itemId)) throw new IllegalArgumentException("Requisição " + itemId + " não encontrada na collection.");

        long now = clock.getAsLong();
        String id = "mon_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        MonitorConfig cfg = new MonitorConfig(
                id, name, itemId, blankToNull(cmd.environmentId()), interval, timeout,
                cmd.expectedStatus(), cmd.maxResponseMs(), cmd.failureThreshold(),
                validation ? jsonPath : "", validation ? blankToNull(cmd.jsonEquals()) : null,
                validation, MonitorState.PENDING, 0, now, now, now, 0L);

        synchronized (lock) {
            monitors.put(id, cfg);
            configGenerations.put(id, 0L);
            pauseGenerations.put(id, 0L);
            history.put(id, new ArrayList<>());
            persistLocked();
            // First run is immediate.
            launchRun(id);
        }
        return get(id);
    }

    @Override
    public Map<String, Object> update(String id, MonitorCommand cmd) {
        if (id == null || id.isBlank()) throw new IllegalArgumentException("id é obrigatório.");
        String name = requireName(cmd == null ? null : cmd.name());
        String itemId = cmd == null ? null : cmd.itemId();
        if (itemId == null || itemId.isBlank()) throw new IllegalArgumentException("itemId é obrigatório.");
        int interval = cmd.intervalSeconds();
        if (interval < MonitorModels.MIN_INTERVAL_SECONDS || interval > MonitorModels.MAX_INTERVAL_SECONDS)
            throw new IllegalArgumentException("intervalSeconds deve estar entre " + MonitorModels.MIN_INTERVAL_SECONDS + " e " + MonitorModels.MAX_INTERVAL_SECONDS + ".");
        int timeout = cmd.timeoutSeconds();
        if (timeout < 1 || timeout > MonitorModels.MAX_TIMEOUT_SECONDS)
            throw new IllegalArgumentException("timeoutSeconds deve estar entre 1 e " + MonitorModels.MAX_TIMEOUT_SECONDS + ".");
        if (cmd.expectedStatus() < 1 || cmd.expectedStatus() > 599)
            throw new IllegalArgumentException("expectedStatus deve estar entre 1 e 599.");
        if (cmd.maxResponseMs() < 0) throw new IllegalArgumentException("maxResponseMs não pode ser negativo.");
        if (cmd.failureThreshold() < 1 || cmd.failureThreshold() > 50)
            throw new IllegalArgumentException("failureThreshold deve estar entre 1 e 50.");
        boolean validation = cmd.validationEnabled();
        String jsonPath = cmd.jsonPath() == null ? "" : cmd.jsonPath().trim();
        if (validation && jsonPath.isBlank()) throw new IllegalArgumentException("jsonPath é obrigatório quando a validação JSON está ativa.");
        if (!itemExists(itemId)) throw new IllegalArgumentException("Requisição " + itemId + " não encontrada na collection.");

        long now = clock.getAsLong();
        synchronized (lock) {
            MonitorConfig current = monitors.get(id);
            if (current == null) return null;
            configGenerations.merge(id, 1L, Long::sum);
            MonitorConfig updated = current.withConfig(
                    name, itemId, blankToNull(cmd.environmentId()), interval, timeout,
                    cmd.expectedStatus(), cmd.maxResponseMs(), cmd.failureThreshold(),
                    validation ? jsonPath : "", validation ? blankToNull(cmd.jsonEquals()) : null,
                    validation, now);
            // Re-arm the schedule so the new interval takes effect promptly.
            // Keep health state/failures; PAUSED stays PAUSED.
            MonitorState keepState = current.state() == MonitorState.PAUSED ? MonitorState.PAUSED : current.state();
            updated = keepState == MonitorState.PAUSED
                    ? updated.withState(MonitorState.PAUSED, current.consecutiveFailures(), current.nextRunAt(), current.lastRunAt(), now)
                    : updated.withState(current.state(), current.consecutiveFailures(), now, current.lastRunAt(), now);
            monitors.put(id, updated);
            persistLocked();
        }
        return get(id);
    }

    @Override
    public boolean delete(String id) {
        if (id == null || id.isBlank()) return false;
        synchronized (lock) {
            MonitorConfig current = monitors.remove(id);
            if (current == null) return false;
            // Cancel in-flight request (orphan cleanup).
            String rid = activeRequests.remove(id);
            if (rid != null) { try { send.cancel(rid); } catch (Exception ignored) { } }
            history.remove(id);
            configGenerations.remove(id);
            pauseGenerations.remove(id);
            running.remove(id);
            persistLocked();
            return true;
        }
    }

    @Override
    public Map<String, Object> setPaused(String id, boolean paused) {
        if (id == null || id.isBlank()) return null;
        synchronized (lock) {
            MonitorConfig current = monitors.get(id);
            if (current == null) return null;
            if (paused == (current.state() == MonitorState.PAUSED)) return viewOf(current);
            pauseGenerations.merge(id, 1L, Long::sum);
            if (paused) {
                // Cancel in-flight request; result will be kept but not applied.
                String rid = activeRequests.get(id);
                if (rid != null) { try { send.cancel(rid); } catch (Exception ignored) { } }
                MonitorConfig updated = current.withState(MonitorState.PAUSED, current.consecutiveFailures(), current.nextRunAt(), current.lastRunAt(), clock.getAsLong());
                monitors.put(id, updated);
            } else {
                // Resume: re-arm for an immediate run.
                int failures = current.consecutiveFailures();
                MonitorState resumeState = failures == 0 ? MonitorState.HEALTHY : (failures >= current.failureThreshold() ? MonitorState.DOWN : MonitorState.DEGRADED);
                MonitorConfig updated = current.withState(resumeState, failures, clock.getAsLong(), current.lastRunAt(), clock.getAsLong());
                monitors.put(id, updated);
                persistLocked();
                launchRun(id);
                return get(id);
            }
            persistLocked();
        }
        return get(id);
    }

    @Override
    public Map<String, Object> history(String id, int limit) {
        if (id == null || id.isBlank()) return null;
        synchronized (lock) {
            MonitorConfig m = monitors.get(id);
            if (m == null) return null;
            List<MonitorRun> runs = new ArrayList<>(history.getOrDefault(id, List.of()));
            runs.sort(Comparator.comparingLong(MonitorRun::ts));
            int max = limit > 0 ? limit : 100;
            List<MonitorRun> recent = new ArrayList<>(runs.subList(Math.max(0, runs.size() - max), runs.size()));
            java.util.Collections.reverse(recent);
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("monitor", viewOf(m));
            out.put("history", runs.stream().map(MonitorSchedulerInteractor::runView).toList());
            out.put("runs", recent.stream().map(MonitorSchedulerInteractor::runView).toList());
            out.put("incidents", incidentViews(m, runs));
            out.put("totalRuns", runs.size());
            return out;
        }
    }

    @Override
    public Map<String, Object> settings() {
        synchronized (lock) {
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("maxConcurrent", maxConcurrent);
            out.put("historyLimit", historyLimit);
            out.put("monitorCount", monitors.size());
            out.put("runningCount", running.size());
            return out;
        }
    }

    @Override
    public Map<String, Object> updateSettings(Map<String, Object> body) {
        if (body == null) throw new IllegalArgumentException("Corpo obrigatório.");
        synchronized (lock) {
            if (body.get("maxConcurrent") != null) {
                maxConcurrent = clampInt(body.get("maxConcurrent"), maxConcurrent, 1, MonitorModels.MAX_CONCURRENT_LIMIT);
            }
            if (body.get("historyLimit") != null) {
                historyLimit = clampInt(body.get("historyLimit"), historyLimit, 50, MonitorModels.MAX_HISTORY_LIMIT);
                for (String id : new ArrayList<>(history.keySet())) pruneHistoryLocked(id);
            }
            persistLocked();
        }
        return settings();
    }

    @Override
    public Map<String, Object> runNow(String id) {
        if (id == null || id.isBlank()) return null;
        synchronized (lock) {
            MonitorConfig m = monitors.get(id);
            if (m == null) return null;
            if (m.state() == MonitorState.PAUSED) {
                throw new IllegalArgumentException("Monitor pausado — retome-o antes de executar.");
            }
            boolean wasRunning = running.contains(id);
            boolean started = wasRunning || launchRun(id);
            if (!started && !wasRunning) {
                // Defer to the next tick so the manual run is not lost: the
                // monitor becomes due immediately. Persist so a restart keeps it.
                MonitorConfig cur = monitors.get(id);
                if (cur != null) {
                    monitors.put(id, cur.withState(cur.state(), cur.consecutiveFailures(),
                            clock.getAsLong(), cur.lastRunAt(), clock.getAsLong()));
                    persistLocked();
                }
            }
            Map<String, Object> view = viewOf(monitors.get(id));
            // queued = the run could not start right now (global limit busy);
            // it will be picked up by the next tick.
            view.put("queued", !wasRunning && !started);
            return view;
        }
    }

    // —— Views ——

    private Map<String, Object> viewOf(MonitorConfig m) {
        List<MonitorRun> runs = history.getOrDefault(m.id(), List.of());
        long now = clock.getAsLong();
        long since = now - ONE_DAY_MS;
        int total = runs.size();
        int ok = 0;
        for (MonitorRun r : runs) if (r.ok()) ok++;
        List<MonitorRun> last24 = new ArrayList<>();
        for (MonitorRun r : runs) if (r.ts() >= since) last24.add(r);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", m.id());
        out.put("name", m.name());
        out.put("itemId", m.itemId());
        out.put("environmentId", m.environmentId());
        out.put("intervalSeconds", m.intervalSeconds());
        out.put("timeoutSeconds", m.timeoutSeconds());
        out.put("expectedStatus", m.expectedStatus());
        out.put("maxResponseMs", m.maxResponseMs());
        out.put("failureThreshold", m.failureThreshold());
        out.put("jsonPath", m.jsonPath());
        out.put("jsonEquals", m.jsonEquals());
        out.put("validationEnabled", m.validationEnabled());
        out.put("state", m.state().name());
        out.put("consecutiveFailures", m.consecutiveFailures());
        out.put("nextRunAt", m.nextRunAt());
        out.put("createdAt", m.createdAt());
        out.put("updatedAt", m.updatedAt());
        out.put("lastRunAt", m.lastRunAt());
        out.put("running", running.contains(m.id()));
        out.put("totalRuns", total);
        out.put("okRuns", ok);
        out.put("availability24h", MonitorModels.availability(last24, since));
        out.put("avgLatency24h", MonitorModels.avgLatency(last24, since));
        out.put("p95Latency24h", MonitorModels.p95(last24, since));
        out.put("recentRuns", recentRunViews(runs, 20));
        out.put("incidents", incidentViews(m, runs));
        return out;
    }

    private List<Map<String, Object>> recentRunViews(List<MonitorRun> runs, int max) {
        List<MonitorRun> sorted = new ArrayList<>(runs);
        sorted.sort(Comparator.comparingLong(MonitorRun::ts));
        int from = Math.max(0, sorted.size() - max);
        List<Map<String, Object>> out = new ArrayList<>();
        for (int i = from; i < sorted.size(); i++) out.add(runView(sorted.get(i)));
        return out;
    }

    private List<Map<String, Object>> incidentViews(MonitorConfig m, List<MonitorRun> runs) {
        long intervalMs = Math.max(m.intervalSeconds(), 1) * 1000L;
        List<Map<String, Object>> out = new ArrayList<>();
        for (MonitorModels.Incident inc : MonitorModels.incidents(runs, intervalMs)) {
            Map<String, Object> iv = new LinkedHashMap<>();
            iv.put("startTs", inc.startTs());
            iv.put("endTs", inc.endTs());
            iv.put("count", inc.count());
            iv.put("lastError", inc.lastError());
            iv.put("lastStatus", inc.lastStatus());
            out.add(iv);
        }
        return out;
    }

    private static Map<String, Object> runView(MonitorRun r) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ts", r.ts());
        out.put("status", r.status());
        out.put("elapsedMs", r.elapsedMs());
        out.put("ok", r.ok());
        out.put("validationOk", r.validationOk());
        out.put("validationDetail", r.validationDetail());
        out.put("error", r.error());
        out.put("consecutiveFailuresAfter", r.consecutiveFailuresAfter());
        out.put("stateAfter", r.stateAfter() == null ? null : r.stateAfter().name());
        return out;
    }

    private boolean itemExists(String itemId) {
        try {
            Map<String, Object> collection = null;
            // The runner loads the collection on every run; here we only need existence.
            return collectionContainsItem(itemId);
        } catch (Exception e) {
            return false;
        }
    }

    private boolean collectionContainsItem(String itemId) {
        // Reuse the runner's collection loading through a lightweight probe.
        return runner.itemExists(itemId);
    }

    // —— Helpers ——

    private String requireName(String name) {
        if (name == null || name.isBlank()) throw new IllegalArgumentException("Nome é obrigatório.");
        if (name.length() > 120) throw new IllegalArgumentException("Nome muito longo (máx 120).");
        return name.trim();
    }

    private static String blankToNull(String s) {
        return (s == null || s.isBlank()) ? null : s.trim();
    }

    private static String str(Object o) {
        return o == null ? null : String.valueOf(o);
    }

    private static long asLong(Object o) {
        if (o instanceof Number n) return n.longValue();
        if (o instanceof String s) { try { return Long.parseLong(s.trim()); } catch (Exception ignored) { } }
        return 0L;
    }

    private static int clampInt(Object o, int def, int min, int max) {
        int v;
        if (o instanceof Number n) v = n.intValue();
        else if (o instanceof String s) { try { v = Integer.parseInt(s.trim()); } catch (Exception e) { v = def; } }
        else v = def;
        return Math.max(min, Math.min(max, v));
    }

    private static MonitorState parseState(String s) {
        if (s == null) return MonitorState.PENDING;
        try { return MonitorState.valueOf(s.toUpperCase()); } catch (Exception e) { return MonitorState.PENDING; }
    }

}
