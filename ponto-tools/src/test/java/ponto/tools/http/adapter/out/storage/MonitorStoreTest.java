package ponto.tools.http.adapter.out.storage;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import ponto.tools.http.domain.MonitorModels;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class MonitorStoreTest {

    @TempDir Path dir;

    @Test
    void roundTripSaveAndLoad() throws IOException {
        MonitorStore store = new MonitorStore(dir.resolve("monitors.json"));
        Map<String, Object> data = Map.of(
                "monitors", List.of(Map.of("id", "mon_1", "name", "API", "state", "HEALTHY")),
                "history", List.of(Map.of("monitorId", "mon_1", "ts", 123L, "ok", true)),
                "settings", Map.of("maxConcurrent", 4, "historyLimit", 250));
        store.save(data);

        MonitorStore reloaded = new MonitorStore(dir.resolve("monitors.json"));
        Map<String, Object> loaded = reloaded.load();
        List<?> monitors = (List<?>) loaded.get("monitors");
        assertEquals(1, monitors.size());
        Map<?, ?> m0 = (Map<?, ?>) monitors.get(0);
        assertEquals("mon_1", m0.get("id"));
        assertEquals("API", m0.get("name"));
        assertEquals("HEALTHY", m0.get("state"));
        Map<?, ?> settings = (Map<?, ?>) loaded.get("settings");
        assertEquals(4, settings.get("maxConcurrent"));
        assertEquals(250, settings.get("historyLimit"));
    }

    @Test
    void missingFileReturnsSkeleton() throws IOException {
        MonitorStore store = new MonitorStore(dir.resolve("does-not-exist.json"));
        Map<String, Object> loaded = store.load();
        assertTrue(((List<?>) loaded.get("monitors")).isEmpty());
        assertTrue(((List<?>) loaded.get("history")).isEmpty());
        Map<?, ?> settings = (Map<?, ?>) loaded.get("settings");
        assertEquals(MonitorModels.DEFAULT_MAX_CONCURRENT, settings.get("maxConcurrent"));
        assertEquals(MonitorModels.DEFAULT_HISTORY_LIMIT, settings.get("historyLimit"));
    }

    @Test
    void corruptFileThrowsLoadError() throws IOException {
        Path file = dir.resolve("monitors.json");
        Files.writeString(file, "{ not valid json !!!", StandardCharsets.UTF_8);
        MonitorStore store = new MonitorStore(file);
        assertThrows(IOException.class, store::load);
    }

    @Test
    void saveCreatesParentDirectoriesAndFile() throws IOException {
        Path file = dir.resolve("nested/deep/monitors.json");
        MonitorStore store = new MonitorStore(file);
        store.save(Map.of("monitors", List.of(), "history", List.of(), "settings", Map.of("maxConcurrent", 2, "historyLimit", 100)));
        assertTrue(Files.isRegularFile(file));
        String text = Files.readString(file, StandardCharsets.UTF_8);
        assertTrue(text.contains("\"maxConcurrent\""), text);
    }

    @Test
    void saveOverwritesPreviousContent() throws IOException {
        Path file = dir.resolve("monitors.json");
        MonitorStore store = new MonitorStore(file);
        store.save(Map.of("monitors", List.of(Map.of("id", "a")), "history", List.of(), "settings", Map.of("maxConcurrent", 3, "historyLimit", 500)));
        store.save(Map.of("monitors", List.of(Map.of("id", "b")), "history", List.of(), "settings", Map.of("maxConcurrent", 3, "historyLimit", 500)));
        Map<String, Object> loaded = store.load();
        List<?> monitors = (List<?>) loaded.get("monitors");
        assertEquals(1, monitors.size());
        assertEquals("b", ((Map<?, ?>) monitors.get(0)).get("id"));
    }
}
