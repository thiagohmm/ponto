package ponto.tools.sql.application.usecase;

import org.junit.jupiter.api.Test;
import ponto.tools.sql.application.port.out.SqlDatabasePort;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** Ranking/filter rules behind the editor autocomplete. */
class SqlCompletionInteractorTest {

    private static Map<String, Object> obj(String name, String schema, String kind) {
        Map<String, Object> m = new HashMap<>();
        if (name != null) m.put("name", name);
        if (schema != null) m.put("schema", schema);
        m.put("kind", kind);
        return m;
    }

    private static List<String> names(List<Map<String, Object>> items) {
        List<String> out = new ArrayList<>();
        for (Map<String, Object> m : items) out.add((String) m.get("name"));
        return out;
    }

    @Test
    void prefixMatchesComeBeforeSubstringMatches() {
        List<Map<String, Object>> items = List.of(
                obj("user_profile", "public", "table"),
                obj("my_user", "public", "table"),
                obj("user", "public", "table"));

        List<String> ranked = names(SqlCompletionInteractor.rank(items, m -> (String) m.get("name"), "user", 10));

        assertEquals(List.of("user", "user_profile", "my_user"), ranked);
    }

    @Test
    void matchIsCaseInsensitiveAndSkipsBlanks() {
        List<Map<String, Object>> items = new ArrayList<>();
        items.add(obj("Clientes", "public", "table"));
        items.add(obj("", "public", "table"));
        items.add(obj(null, "public", "table"));
        items.add(obj("orders", "public", "table"));

        List<String> ranked = names(SqlCompletionInteractor.rank(items, m -> (String) m.get("name"), "CLIENT", 10));

        assertEquals(List.of("Clientes"), ranked);
    }

    @Test
    void emptyPrefixKeepsEverythingSortedAlphabetically() {
        List<Map<String, Object>> items = List.of(
                obj("zebra", "public", "table"),
                obj("apple", "public", "table"),
                obj("Mango", "public", "table"));

        List<String> ranked = names(SqlCompletionInteractor.rank(items, m -> (String) m.get("name"), "  ", 10));

        assertEquals(List.of("apple", "Mango", "zebra"), ranked);
    }

    @Test
    void limitIsRespected() {
        List<Map<String, Object>> items = List.of(
                obj("a1", "public", "table"), obj("a2", "public", "table"),
                obj("a3", "public", "table"), obj("a4", "public", "table"));

        assertEquals(2, SqlCompletionInteractor.rank(items, m -> (String) m.get("name"), "a", 2).size());
    }

    @Test
    void invalidatesCachedMetadataPerConnection() throws Exception {
        RecordingPort port = new RecordingPort();
        SqlCompletionInteractor interactor = new SqlCompletionInteractor(port);

        interactor.complete("c1", "cli", null, null, 10);
        assertEquals(1, port.objectCalls);

        // Second call reuses the cached snapshot (no extra metadata fetch).
        interactor.complete("c1", "ord", null, null, 10);
        assertEquals(1, port.objectCalls);

        interactor.invalidate("c1");
        interactor.complete("c1", "cli", null, null, 10);
        assertEquals(2, port.objectCalls);

        // Other connections keep their own cache.
        interactor.complete("c2", "cli", null, null, 10);
        assertEquals(3, port.objectCalls);
    }

    @Test
    void returnsTablesAndColumnsForTheTypedPrefix() throws Exception {
        SqlCompletionInteractor interactor = new SqlCompletionInteractor(new RecordingPort());

        // Prefix matches a table name; no column contains "cli".
        Map<String, Object> byTable = interactor.complete("c1", "cli", null, "clients", 10);
        assertEquals(List.of("clients"), names((List<Map<String, Object>>) byTable.get("tables")));
        assertEquals(List.of(), names((List<Map<String, Object>>) byTable.get("columns")));

        // Prefix matches a column of the hinted table.
        Map<String, Object> byColumn = interactor.complete("c1", "id", null, "clients", 10);
        assertEquals(List.of(), names((List<Map<String, Object>>) byColumn.get("tables")));
        assertEquals(List.of("id"), names((List<Map<String, Object>>) byColumn.get("columns")));
    }

    /** Minimal fake port counting metadata calls. */
    private static final class RecordingPort implements SqlDatabasePort {
        int objectCalls;

        @Override
        public List<Map<String, Object>> searchObjects(String connectionId, String prefix, int limit) {
            objectCalls++;
            return List.of(obj("clients", "public", "table"), obj("orders", "public", "table"));
        }

        @Override
        public List<Map<String, Object>> listColumns(String connectionId, String schema, String table) {
            return List.of(
                    Map.of("name", "id", "type", "integer"),
                    Map.of("name", "name", "type", "varchar"));
        }

        @Override public ponto.tools.sql.domain.SqlModels.Secrets loadSecrets(String connectionId) { return null; }
        @Override public boolean isReadOnly(String connectionId) { return false; }
        @Override public Map<String, Object> testDraft(Map<String, Object> draft, ponto.tools.sql.domain.SqlModels.Secrets secrets) { return Map.of(); }
        @Override public Map<String, Object> testSaved(String connectionId) { return Map.of(); }
        @Override public Map<String, Object> executeQuery(String connectionId, String sql, int maxRows) { return Map.of(); }
        @Override public Map<String, Object> explainQuery(String connectionId, String sql) { return Map.of(); }
        @Override public List<Map<String, Object>> listSchemas(String connectionId) { return List.of(); }
        @Override public List<Map<String, Object>> listTables(String connectionId, String schema) { return List.of(); }
        @Override public List<String> primaryKeys(String connectionId, String schema, String table) { return List.of(); }
        @Override public Map<String, Object> tableDetails(String connectionId, String schema, String table) { return Map.of(); }
        @Override public Map<String, Object> tableData(String connectionId, String schema, String table, int limit, int offset,
                                                      String whereClause, List<ponto.tools.sql.domain.SqlModels.OrderSpec> orders,
                                                      List<String> columns) { return Map.of(); }
        @Override public long tableCount(String connectionId, String schema, String table, String whereClause) { return 0; }
        @Override public Map<String, Object> groupData(String connectionId, String schema, String table, String whereClause,
                                                      List<String> groupCols, List<ponto.tools.sql.domain.SqlModels.AggregateSpec> aggs,
                                                      int limit) { return Map.of(); }
        @Override public Map<String, Object> batchEdit(String connectionId, String schema, String table,
                                                      List<Map<String, Object>> inserts, List<Map<String, Object>> updates,
                                                      List<Map<String, Object>> deletes, boolean dryRun) { return Map.of(); }
        @Override public int insertRow(String connectionId, String schema, String table, Map<String, Object> row) { return 0; }
        @Override public int updateRow(String connectionId, String schema, String table, Map<String, Object> where, Map<String, Object> set) { return 0; }
        @Override public int deleteRow(String connectionId, String schema, String table, Map<String, Object> where) { return 0; }
    }
}