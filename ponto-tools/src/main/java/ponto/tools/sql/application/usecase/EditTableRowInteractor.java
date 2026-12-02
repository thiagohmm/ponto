package ponto.tools.sql.application.usecase;

import ponto.tools.sql.application.port.in.EditTableRowUseCase;
import ponto.tools.sql.application.port.out.SqlDatabasePort;

import java.util.List;
import java.util.Map;

public final class EditTableRowInteractor implements EditTableRowUseCase {
    private final SqlDatabasePort db;
    public EditTableRowInteractor(SqlDatabasePort db) { this.db = db; }
    @Override public boolean isReadOnly(String connectionId) { return db.isReadOnly(connectionId); }
    @Override public Map<String, Object> batchEdit(String connectionId, String schema, String table, List<Map<String, Object>> inserts, List<Map<String, Object>> updates, List<Map<String, Object>> deletes, boolean dryRun) throws Exception {
        return db.batchEdit(connectionId, schema, table, inserts, updates, deletes, dryRun);
    }
    @Override public int insert(String connectionId, String schema, String table, Map<String, Object> row) throws Exception {
        return db.insertRow(connectionId, schema, table, row);
    }
    @Override public int update(String connectionId, String schema, String table, Map<String, Object> where, Map<String, Object> set) throws Exception {
        return db.updateRow(connectionId, schema, table, where, set);
    }
    @Override public int delete(String connectionId, String schema, String table, Map<String, Object> where) throws Exception {
        return db.deleteRow(connectionId, schema, table, where);
    }
}
