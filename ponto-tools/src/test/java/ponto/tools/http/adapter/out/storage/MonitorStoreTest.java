package ponto.tools.http.adapter.out.storage;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import ponto.tools.http.application.usecase.MonitorCodec;
import ponto.tools.http.domain.MonitorModels.Monitor;
import ponto.tools.http.domain.MonitorModels.MonitorState;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** Real file persistence: round-trip, missing/corrupted files, versioning. */
class MonitorStoreTest {

    private static Map<String, Object> doc(String id, String name) {
        Monitor m = new Monitor(new ponto.tools.http.domain.MonitorModels.MonitorConfig(
                id, name, null, Map.of("method", "GET", "url", "http://fake/" + id),
                60, 30, 200, 5000L, 3, null, null, 1L));
        m.runtime.state = MonitorState.HEALTHY;
        m.runtime.lastRunAt = 123L;
        return MonitorCodec.toMap(m);
    }

    @Test
    void saveAndLoadRoundTrip(@TempDir Path dir) {
        MonitorStore store = new MonitorStore(dir.resolve("monitors.json"));
        assertTrue(store.loadMonitors().isEmpty(), "missing file must load as empty");

        store.saveMonitors(List.of(doc("mon_1", "Um"), doc("mon_2", "Dois")));
        List<Map<String, Object>> loaded = store.loadMonitors();
        assertEquals(2, loaded.size());
        // full codec round-trip through the real file
        assertEquals("mon_1", MonitorCodec.fromMap(loaded.get(0)).config.id());
        Monitor back = MonitorCodec.fromMap(loaded.get(1));
        assertEquals("Dois", back.config.name());
        assertEquals(MonitorState.HEALTHY, back.runtime.state);
        assertEquals(123L, back.runtime.lastRunAt);
        assertTrue(Files.isRegularFile(store.path()));
    }

    @Test
    void savesAreIdempotentAndOverwrite(@TempDir Path dir) {
        MonitorStore store = new MonitorStore(dir.resolve("monitors.json"));
        store.saveMonitors(List.of(doc("mon_1", "Um")));
        store.saveMonitors(List.of(doc("mon_1", "Um editado"), doc("mon_2", "Dois")));
        List<Map<String, Object>> loaded = store.loadMonitors();
        assertEquals(2, loaded.size());
        assertEquals("Um editado", MonitorCodec.fromMap(loaded.get(0)).config.name());
    }

    @Test
    void emptySaveProducesEmptyLoad(@TempDir Path dir) {
        MonitorStore store = new MonitorStore(dir.resolve("monitors.json"));
        store.saveMonitors(List.of(doc("mon_1", "Um")));
        store.saveMonitors(List.of());
        assertTrue(store.loadMonitors().isEmpty());
        store.saveMonitors(null);
        assertTrue(store.loadMonitors().isEmpty());
    }

    @Test
    void corruptedFileLoadsAsEmptyAndDoesNotCrash(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("monitors.json");
        Files.writeString(file, "{ this is not json [[", StandardCharsets.UTF_8);
        MonitorStore store = new MonitorStore(file);
        assertTrue(store.loadMonitors().isEmpty());
        // and the store still works afterwards
        store.saveMonitors(List.of(doc("mon_1", "Um")));
        assertEquals(1, store.loadMonitors().size());
    }

    @Test
    void blankFileLoadsAsEmpty(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("monitors.json");
        Files.writeString(file, "   ", StandardCharsets.UTF_8);
        assertTrue(new MonitorStore(file).loadMonitors().isEmpty());
    }

    @Test
    void unknownVersionLoadsAsEmptyButKeepsTheFile(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("monitors.json");
        Files.writeString(file,
                "{\"version\":99,\"monitors\":[{\"config\":{\"id\":\"futuro\"}}]}",
                StandardCharsets.UTF_8);
        MonitorStore store = new MonitorStore(file);
        assertTrue(store.loadMonitors().isEmpty(), "future format must not crash");
        assertTrue(Files.readString(file).contains("futuro"), "unknown file must be left untouched");
    }

    @Test
    void documentWithoutVersionIsAcceptedLeniently(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("monitors.json");
        Files.writeString(file,
                "{\"monitors\":[{\"config\":{\"id\":\"manual\",\"name\":\"M\"}}]}",
                StandardCharsets.UTF_8);
        List<Map<String, Object>> loaded = new MonitorStore(file).loadMonitors();
        assertEquals(1, loaded.size(), "hand-edited docs without version still load");
        assertEquals("manual", MonitorCodec.fromMap(loaded.get(0)).config.id());
    }

    @Test
    void nestedDirectoriesAreCreated(@TempDir Path dir) {
        MonitorStore store = new MonitorStore(dir.resolve("a/b/c/monitors.json"));
        store.saveMonitors(List.of(doc("mon_1", "Um")));
        assertEquals(1, store.loadMonitors().size());
    }

    @Test
    void defaultPathSitsNextToCollectionJson() {
        Path p = MonitorStore.defaultPath();
        assertEquals("monitors.json", p.getFileName().toString());
        Path collection = ponto.tools.http.adapter.out.storage.CollectionStore.defaultPath();
        assertEquals(collection.getParent(), p.getParent());
    }
}
