package ponto.tools.http.adapter.out.storage;

import ponto.tools.http.application.port.out.CollectionStorePort;
import ponto.tools.http.application.port.out.MonitorStorePort;
import ponto.tools.http.domain.monitor.MonitorDomain;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantReadWriteLock;

/**
 * Persists monitors in {@code monitors.json} beside the collection file, using
 * the same atomic-replace + read/write-lock discipline as {@link CollectionStore}.
 * Survives restarts: configs, states, next-run instants and history are on disk.
 */
public final class MonitorStore implements MonitorStorePort {

    // Lock is shared per file path, not per instance: two MonitorStore objects
    // over the same file (e.g. a manager replaced at restart) must not race on
    // the shared .tmp staging file or read a half-written main file.
    private static final ConcurrentHashMap<Path, ReentrantReadWriteLock> LOCKS = new ConcurrentHashMap<>();

    private final Path file;
    private final ReentrantReadWriteLock lock;
    private final tools.jackson.databind.json.JsonMapper json = new tools.jackson.databind.json.JsonMapper();

    public MonitorStore(Path file) {
        this.file = file;
        this.lock = LOCKS.computeIfAbsent(file.toAbsolutePath().normalize(), k -> new ReentrantReadWriteLock());
    }

    public static MonitorStore defaultStore(CollectionStorePort collection) {
        Path parent = collection.path().getParent();
        return new MonitorStore(parent == null ? Path.of("monitors.json") : parent.resolve("monitors.json"));
    }

    @Override public Path path() { return file; }

    private Map<String, Object> readAll() throws IOException {
        if (!Files.isRegularFile(file)) return new LinkedHashMap<>();
        String text = Files.readString(file, StandardCharsets.UTF_8);
        if (text.isBlank()) return new LinkedHashMap<>();
        Map<String, Object> data = json.readValue(text, Map.class);
        return data == null ? new LinkedHashMap<>() : data;
    }

    private void writeAll(Map<String, Object> data) throws IOException {
        Files.createDirectories(file.getParent());
        Path tmp = file.resolveSibling(file.getFileName() + "." + java.util.UUID.randomUUID() + ".tmp");
        Files.write(tmp, json.writerWithDefaultPrettyPrinter().writeValueAsBytes(data));
        try {
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static List<Map<String, Object>> monitors(Map<String, Object> root) {
        List<Map<String, Object>> out = new ArrayList<>();
        if (root.get("monitors") instanceof List<?> l)
            for (Object e : l) if (e instanceof Map<?, ?> m) out.add(new LinkedHashMap<>((Map<String, Object>) m));
        return out;
    }

    private static Map<String, Object> byId(List<Map<String, Object>> ms, String id) {
        for (Map<String, Object> m : ms) if (id.equals(m.get("id"))) return m;
        return null;
    }

    @Override public MonitorDomain.MonitorSettings settings() throws IOException {
        lock.readLock().lock();
        try {
            Object s = readAll().get("settings");
            if (s instanceof Map<?, ?> m) {
                return new MonitorDomain.MonitorSettings(num(m.get("retentionDays"), 7),
                        num(m.get("maxConcurrency"), 4), num(m.get("tickSeconds"), 1));
            }
            return MonitorDomain.MonitorSettings.DEFAULT;
        } finally { lock.readLock().unlock(); }
    }

    @Override public void saveSettings(MonitorDomain.MonitorSettings settings) throws IOException {
        lock.writeLock().lock();
        try {
            Map<String, Object> root = readAll();
            Map<String, Object> s = new LinkedHashMap<>();
            s.put("retentionDays", settings.retentionDays());
            s.put("maxConcurrency", settings.maxConcurrency());
            s.put("tickSeconds", settings.tickSeconds());
            root.put("settings", s);
            writeAll(root);
        } finally { lock.writeLock().unlock(); }
    }

    @Override public List<MonitorDomain.MonitorConfig> list() throws IOException {
        lock.readLock().lock();
        try { return monitors(readAll()).stream().map(MonitorStore::toConfig).toList(); }
        finally { lock.readLock().unlock(); }
    }

    @Override public MonitorDomain.MonitorConfig find(String id) throws IOException {
        lock.readLock().lock();
        try {
            Map<String, Object> m = byId(monitors(readAll()), id);
            return m == null ? null : toConfig(m);
        } finally { lock.readLock().unlock(); }
    }

    @Override public MonitorDomain.MonitorConfig save(MonitorDomain.MonitorConfig config) throws IOException {
        lock.writeLock().lock();
        try {
            Map<String, Object> root = readAll();
            List<Map<String, Object>> ms = monitors(root);
            Map<String, Object> existing = byId(ms, config.id());
            Map<String, Object> entry = toMap(config);
            if (existing != null) {
                entry.put("state", existing.get("state"));
                entry.put("history", existing.get("history"));
            } else {
                entry.put("state", toStateMap(MonitorDomain.MonitorState.pending()));
                entry.put("history", List.of());
            }
            if (existing != null) ms.set(ms.indexOf(existing), entry); else ms.add(entry);
            root.put("monitors", ms);
            writeAll(root);
            return config;
        } finally { lock.writeLock().unlock(); }
    }

    @Override public void delete(String id) throws IOException {
        lock.writeLock().lock();
        try {
            Map<String, Object> root = readAll();
            List<Map<String, Object>> ms = monitors(root);
            ms.removeIf(m -> id.equals(m.get("id")));
            root.put("monitors", ms);
            writeAll(root);
        } finally { lock.writeLock().unlock(); }
    }

    @Override public MonitorDomain.MonitorState state(String id) throws IOException {
        lock.readLock().lock();
        try {
            Map<String, Object> m = byId(monitors(readAll()), id);
            if (m == null) return null;
            Object s = m.get("state");
            return s instanceof Map<?, ?> sm ? toState((Map<String, Object>) sm) : MonitorDomain.MonitorState.pending();
        } finally { lock.readLock().unlock(); }
    }

    @Override public void recordRun(String id, MonitorDomain.MonitorState newState, MonitorDomain.MonitorRun run,
                                    MonitorDomain.MonitorSettings settings) throws IOException {
        lock.writeLock().lock();
        try {
            Map<String, Object> root = readAll();
            List<Map<String, Object>> ms = monitors(root);
            Map<String, Object> entry = byId(ms, id);
            if (entry == null) return; // deleted while running: discard, never resurrect
            entry.put("state", toStateMap(newState));
            List<Map<String, Object>> hist = new ArrayList<>();
            if (entry.get("history") instanceof List<?> l)
                for (Object e : l) if (e instanceof Map<?, ?> m) hist.add(new LinkedHashMap<>((Map<String, Object>) m));
            hist.add(toRunMap(run));
            Instant cutoff = run.executedAt().minusSeconds(settings.retentionDays() * 86400L);
            hist.removeIf(h -> {
                try { return Instant.parse(String.valueOf(h.get("executedAt"))).isBefore(cutoff); }
                catch (Exception ex) { return false; }
            });
            entry.put("history", hist);
            root.put("monitors", ms);
            writeAll(root);
        } finally { lock.writeLock().unlock(); }
    }

    @Override public Map<String, MonitorDomain.MonitorState> states() throws IOException {
        lock.readLock().lock();
        try {
            Map<String, MonitorDomain.MonitorState> out = new LinkedHashMap<>();
            for (Map<String, Object> m : monitors(readAll())) {
                Object s = m.get("state");
                if (s instanceof Map<?, ?> sm) out.put(str(m.get("id")), toState((Map<String, Object>) sm));
            }
            return out;
        } finally { lock.readLock().unlock(); }
    }

    @Override public void updateState(String id, MonitorDomain.MonitorState state) throws IOException {
        lock.writeLock().lock();
        try {
            Map<String, Object> root = readAll();
            List<Map<String, Object>> ms = monitors(root);
            Map<String, Object> entry = byId(ms, id);
            if (entry == null) return;
            entry.put("state", toStateMap(state));
            root.put("monitors", ms);
            writeAll(root);
        } finally { lock.writeLock().unlock(); }
    }

    @Override public List<MonitorDomain.MonitorRun> history(String id, int limit) throws IOException {
        lock.readLock().lock();
        try {
            Map<String, Object> m = byId(monitors(readAll()), id);
            if (m == null || !(m.get("history") instanceof List<?> l)) return List.of();
            List<MonitorDomain.MonitorRun> out = new ArrayList<>();
            for (Object e : l) if (e instanceof Map<?, ?> hm) out.add(toRun((Map<String, Object>) hm));
            out.sort((a, b) -> b.executedAt().compareTo(a.executedAt())); // newest first
            int lim = limit <= 0 ? Integer.MAX_VALUE : Math.min(limit, 10000);
            return out.size() > lim ? out.subList(0, lim) : out;
        } finally { lock.readLock().unlock(); }
    }

    @Override public void prune(Instant now, MonitorDomain.MonitorSettings settings) throws IOException {
        lock.writeLock().lock();
        try {
            Map<String, Object> root = readAll();
            List<Map<String, Object>> ms = monitors(root);
            Instant cutoff = now.minusSeconds(settings.retentionDays() * 86400L);
            for (Map<String, Object> entry : ms) {
                if (entry.get("history") instanceof List<?> l) {
                    List<Map<String, Object>> kept = new ArrayList<>();
                    for (Object e : l) {
                        if (e instanceof Map<?, ?> hm) {
                            try {
                                if (!Instant.parse(String.valueOf(hm.get("executedAt"))).isBefore(cutoff)) kept.add(new LinkedHashMap<>((Map<String, Object>) hm));
                            } catch (Exception ignored) { kept.add(new LinkedHashMap<>((Map<String, Object>) hm)); }
                        }
                    }
                    entry.put("history", kept);
                }
            }
            root.put("monitors", ms);
            writeAll(root);
        } finally { lock.writeLock().unlock(); }
    }

    // —— mapping ——

    static MonitorDomain.MonitorConfig toConfig(Map<String, Object> m) {
        Set<Integer> statuses = new TreeSet<>();
        if (m.get("expectedStatuses") instanceof List<?> l)
            for (Object e : l) if (e instanceof Number n) statuses.add(n.intValue());
        if (statuses.isEmpty() && m.get("expectedStatus") instanceof Number n) statuses.add(n.intValue());
        if (statuses.isEmpty()) statuses.add(200);
        return new MonitorDomain.MonitorConfig(str(m.get("id")), str(m.get("name")), str(m.get("requestId")),
                num(m.get("intervalSeconds"), 60), num(m.get("timeoutSeconds"), 30), statuses,
                numLong(m.get("maxResponseMs"), 5000), num(m.get("failureThreshold"), 3),
                str(m.get("jsonPath")), str(m.get("expectedValue")), str(m.get("environmentId")),
                m.get("enabled") == null || Boolean.TRUE.equals(m.get("enabled")));
    }

    static Map<String, Object> toMap(MonitorDomain.MonitorConfig c) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", c.id()); m.put("name", c.name()); m.put("requestId", c.requestId());
        m.put("intervalSeconds", c.intervalSeconds()); m.put("timeoutSeconds", c.timeoutSeconds());
        m.put("expectedStatuses", new ArrayList<>(c.expectedStatuses()));
        m.put("maxResponseMs", c.maxResponseMs()); m.put("failureThreshold", c.failureThreshold());
        m.put("jsonPath", c.jsonPath()); m.put("expectedValue", c.expectedValue());
        m.put("environmentId", c.environmentId()); m.put("enabled", c.enabled());
        return m;
    }

    static MonitorDomain.MonitorState toState(Map<String, Object> s) {
        MonitorDomain.Health h;
        try { h = MonitorDomain.Health.valueOf(String.valueOf(s.get("health"))); }
        catch (Exception e) { h = MonitorDomain.Health.PENDING; }
        return new MonitorDomain.MonitorState(h, num(s.get("consecutiveFailures"), 0),
                instant(s.get("lastRunAt")), instant(s.get("nextRunAt")), instant(s.get("lastSuccessAt")));
    }

    static Map<String, Object> toStateMap(MonitorDomain.MonitorState s) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("health", s.health().name()); m.put("consecutiveFailures", s.consecutiveFailures());
        m.put("lastRunAt", iso(s.lastRunAt())); m.put("nextRunAt", iso(s.nextRunAt())); m.put("lastSuccessAt", iso(s.lastSuccessAt()));
        return m;
    }

    static MonitorDomain.MonitorRun toRun(Map<String, Object> h) {
        MonitorDomain.Outcome o;
        try { o = MonitorDomain.Outcome.valueOf(String.valueOf(h.get("outcome"))); }
        catch (Exception e) { o = MonitorDomain.Outcome.FAILURE; }
        Instant at = instant(h.get("executedAt"));
        return new MonitorDomain.MonitorRun(str(h.get("id")), at == null ? Instant.EPOCH : at,
                num(h.get("status"), 0), numLong(h.get("elapsedMs"), 0), o,
                str(h.get("validationDetail")), str(h.get("error")));
    }

    static Map<String, Object> toRunMap(MonitorDomain.MonitorRun r) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", r.id()); m.put("executedAt", iso(r.executedAt())); m.put("status", r.status());
        m.put("elapsedMs", r.elapsedMs()); m.put("outcome", r.outcome().name());
        m.put("validationDetail", r.validationDetail()); m.put("error", r.error());
        return m;
    }

    private static String str(Object o) { return o == null ? null : String.valueOf(o); }
    private static int num(Object o, int d) { return o instanceof Number n ? n.intValue() : d; }
    private static long numLong(Object o, long d) { return o instanceof Number n ? n.longValue() : d; }
    private static String iso(Instant i) { return i == null ? null : i.toString(); }
    private static Instant instant(Object o) {
        if (o == null) return null;
        try { return Instant.parse(String.valueOf(o)); } catch (Exception e) { return null; }
    }
}
