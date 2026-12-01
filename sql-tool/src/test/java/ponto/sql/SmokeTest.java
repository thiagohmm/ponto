package ponto.sql;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class SmokeTest {

    @TempDir Path tmp;

    @Test
    void storeRoundTrip() throws Exception {
        SqlStore store = new SqlStore(tmp.resolve("connections.json"));
        Map<String, Object> c = Map.of(
                "name", "Test PG", "type", "POSTGRESQL",
                "host", "127.0.0.1", "port", 5432,
                "database", "ponto", "user", "postgres");
        Map<String, Object> saved = store.upsert(c);
        assertNotNull(saved.get("id"));
        assertEquals("Test PG", saved.get("name"));
        assertEquals("POSTGRESQL", saved.get("type"));
        assertTrue((Boolean) saved.get("secret"));

        // no password in the JSON
        String text = java.nio.file.Files.readString(tmp.resolve("connections.json"));
        assertFalse(text.contains("password"));

        // second upsert with same id replaces, does not duplicate
        saved.put("name", "Test PG 2");
        Map<String, Object> updated = store.upsert(saved);
        assertEquals("Test PG 2", updated.get("name"));
        assertEquals(1, store.connections().size());
    }

    @Test
    void splitStatements() {
        List<String> parts = JdbcExecutor.splitStatements(
                "SELECT 1; SELECT ';'; -- comment ;\nSELECT 2");
        assertEquals(3, parts.size());
        assertTrue(parts.get(1).contains("';'"));
    }

    @Test
    void csvExport() {
        Map<String, Object> row = Map.of("a", "1,5", "b", "x\"y");
        String out = ExportService.csv(List.of("a", "b"), List.of(row));
        assertTrue(out.contains("a,b"));
        assertTrue(out.contains("\"1,5\""));
        assertTrue(out.contains("\"x\"\"y\""));
    }

    @Test
    void validationRejectsBadConnection() {
        SqlStore store = new SqlStore(tmp.resolve("c2.json"));
        assertThrows(IllegalArgumentException.class,
                () -> store.upsert(Map.of("name", "", "type", "POSTGRESQL", "host", "h", "port", 1, "user", "u")));
        assertThrows(IllegalArgumentException.class,
                () -> store.upsert(Map.of("name", "x", "type", "INFORMIX", "host", "h", "port", 1, "user", "u")));
    }
}
