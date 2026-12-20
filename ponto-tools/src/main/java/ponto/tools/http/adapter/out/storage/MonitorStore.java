package ponto.tools.http.adapter.out.storage;

import ponto.tools.http.application.port.out.MonitorStorePort;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.locks.ReentrantReadWriteLock;

/**
 * Persists monitors on disk — same location, style and atomic-write strategy
 * as {@link CollectionStore} (default
 * {@code ~/.local/share/ponto-http/monitors.json}, override
 * {@code PONTO_HTTP_DATA}). The document is versioned so future formats can
 * migrate; unknown versions are treated as empty rather than crashing.
 */
public final class MonitorStore implements MonitorStorePort {

    public static final int VERSION = 1;

    private final Path file;
    private final tools.jackson.databind.json.JsonMapper json = new tools.jackson.databind.json.JsonMapper();
    private final ReentrantReadWriteLock lock = new ReentrantReadWriteLock();

    public MonitorStore(Path file) {
        this.file = file;
    }

    public static MonitorStore defaultStore() {
        return new MonitorStore(defaultPath());
    }

    /** monitors.json next to collection.json (same data dir / override). */
    public static Path defaultPath() {
        return CollectionStore.defaultPath().getParent().resolve("monitors.json");
    }

    @Override
    public Path path() {
        return file;
    }

    @Override
    @SuppressWarnings("unchecked")
    public List<Map<String, Object>> loadMonitors() {
        lock.readLock().lock();
        try {
            if (!Files.isRegularFile(file)) return List.of();
            String text = Files.readString(file, StandardCharsets.UTF_8);
            if (text.isBlank()) return List.of();
            Map<String, Object> doc = json.readValue(text, Map.class);
            if (doc == null) return List.of();
            Object version = doc.get("version");
            if (version instanceof Number n && n.intValue() != VERSION) {
                // Unknown future format: keep the file untouched, start empty.
                return List.of();
            }
            List<Map<String, Object>> out = new ArrayList<>();
            if (doc.get("monitors") instanceof List<?> list) {
                for (Object o : list) {
                    if (o instanceof Map<?, ?> m) out.add((Map<String, Object>) m);
                }
            }
            return out;
        } catch (IOException e) {
            return List.of();
        } catch (RuntimeException e) {
            // Corrupted document must not prevent the app from starting.
            return List.of();
        } finally {
            lock.readLock().unlock();
        }
    }

    @Override
    public void saveMonitors(List<Map<String, Object>> monitors) {
        lock.writeLock().lock();
        try {
            Files.createDirectories(file.getParent());
            Map<String, Object> doc = new LinkedHashMap<>();
            doc.put("version", VERSION);
            doc.put("monitors", monitors == null ? List.of() : monitors);
            byte[] bytes = json.writerWithDefaultPrettyPrinter().writeValueAsBytes(doc);
            writeAtomic(bytes);
        } catch (IOException e) {
            throw new IllegalStateException("Falha ao salvar monitores em " + file + ": " + e.getMessage(), e);
        } finally {
            lock.writeLock().unlock();
        }
    }

    private void writeAtomic(byte[] bytes) throws IOException {
        Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
        try {
            Files.write(tmp, bytes);
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            // atomic move can fail across filesystems; retry plain replace
            Files.write(file, bytes);
        }
    }
}
