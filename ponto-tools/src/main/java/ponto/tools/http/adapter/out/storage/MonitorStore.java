package ponto.tools.http.adapter.out.storage;

import ponto.tools.http.application.port.out.MonitorStorePort;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.locks.ReentrantReadWriteLock;

/**
 * Persists monitors + execution history on disk (JSON, atomic writes).
 * Default path: {@code ~/.local/share/ponto-http/monitors.json}
 * (or {@code %LOCALAPPDATA%\ponto-http\monitors.json} on Windows),
 * overridable via the {@code PONTO_HTTP_DATA} environment variable.
 */
public final class MonitorStore implements MonitorStorePort {

    private final Path file;
    private final tools.jackson.databind.json.JsonMapper json = new tools.jackson.databind.json.JsonMapper();
    private final ReentrantReadWriteLock lock = new ReentrantReadWriteLock();
    private volatile long revision;

    public MonitorStore(Path file) {
        this.file = file;
        this.revision = Files.exists(file) ? file.toFile().lastModified() : 0L;
    }

    public static MonitorStore defaultStore() {
        return new MonitorStore(defaultPath());
    }

    public static Path defaultPath() {
        String override = System.getenv("PONTO_HTTP_DATA");
        if (override != null && !override.isBlank()) {
            return Path.of(override.trim()).resolve("monitors.json");
        }
        String home = System.getProperty("user.home", ".");
        String os = System.getProperty("os.name", "").toLowerCase();
        Path dir;
        if (os.contains("win")) {
            String local = System.getenv("LOCALAPPDATA");
            dir = (local != null && !local.isBlank())
                    ? Path.of(local, "ponto-http")
                    : Path.of(home, ".ponto-http");
        } else {
            dir = Path.of(home, ".local", "share", "ponto-http");
        }
        return dir.resolve("monitors.json");
    }

    public Path path() {
        return file;
    }

    public long revision() {
        return revision;
    }

    /** Empty skeleton: no monitors, no history, default settings. */
    public Map<String, Object> empty() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("monitors", java.util.List.of());
        out.put("history", java.util.List.of());
        out.put("settings", Map.of(
                "maxConcurrent", ponto.tools.http.domain.MonitorModels.DEFAULT_MAX_CONCURRENT,
                "historyLimit", ponto.tools.http.domain.MonitorModels.DEFAULT_HISTORY_LIMIT));
        out.put("revision", revision);
        return out;
    }

    @SuppressWarnings("unchecked")
    public Map<String, Object> load() throws IOException {
        lock.readLock().lock();
        try {
            if (!Files.isRegularFile(file)) {
                return empty();
            }
            String text = Files.readString(file, StandardCharsets.UTF_8);
            if (text.isBlank()) return empty();
            Map<String, Object> data;
            try {
                data = json.readValue(text, Map.class);
            } catch (Exception e) {
                throw new IOException("monitors.json corrompido: " + e.getMessage(), e);
            }
            if (data == null) data = empty();
            if (!(data.get("monitors") instanceof java.util.List)) data.put("monitors", java.util.List.of());
            if (!(data.get("history") instanceof java.util.List)) data.put("history", java.util.List.of());
            Object settings = data.get("settings");
            if (!(settings instanceof Map)) {
                data.put("settings", Map.of(
                        "maxConcurrent", ponto.tools.http.domain.MonitorModels.DEFAULT_MAX_CONCURRENT,
                        "historyLimit", ponto.tools.http.domain.MonitorModels.DEFAULT_HISTORY_LIMIT));
            } else {
                Map<String, Object> s = (Map<String, Object>) settings;
                if (!s.containsKey("maxConcurrent")) s.put("maxConcurrent", ponto.tools.http.domain.MonitorModels.DEFAULT_MAX_CONCURRENT);
                if (!s.containsKey("historyLimit")) s.put("historyLimit", ponto.tools.http.domain.MonitorModels.DEFAULT_HISTORY_LIMIT);
            }
            data.put("revision", revision);
            return data;
        } finally {
            lock.readLock().unlock();
        }
    }

    public Map<String, Object> save(Map<String, Object> data) throws IOException {
        if (data == null) throw new IllegalArgumentException("Monitores vazios.");
        lock.writeLock().lock();
        try {
            Files.createDirectories(file.getParent());
            Map<String, Object> copy = new LinkedHashMap<>(data);
            copy.remove("revision");
            Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
            byte[] bytes = json.writerWithDefaultPrettyPrinter().writeValueAsBytes(copy);
            Files.write(tmp, bytes);
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            revision = System.currentTimeMillis();
            copy.put("revision", revision);
            return copy;
        } catch (IOException e) {
            try {
                Map<String, Object> copy = new LinkedHashMap<>(data);
                copy.remove("revision");
                byte[] bytes = json.writerWithDefaultPrettyPrinter().writeValueAsBytes(copy);
                Files.write(file, bytes);
                revision = System.currentTimeMillis();
                copy.put("revision", revision);
                return copy;
            } catch (IOException e2) {
                e2.addSuppressed(e);
                throw e2;
            }
        } finally {
            lock.writeLock().unlock();
        }
    }
}
