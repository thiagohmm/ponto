package ponto.tools.sql.application.usecase;

import ponto.tools.sql.application.port.in.BrowseSchemaQuery;
import ponto.tools.sql.application.port.out.SqlDatabasePort;
import ponto.tools.sql.domain.SqlModels;

import java.util.List;
import java.util.Map;

public final class BrowseSchemaInteractor implements BrowseSchemaQuery {
    private final SqlDatabasePort db;
    public BrowseSchemaInteractor(SqlDatabasePort db) { this.db = db; }
    @Override public List<Map<String, Object>> schemas(String connectionId) throws Exception { return db.listSchemas(connectionId); }
    @Override public List<Map<String, Object>> tables(String connectionId, String schema) throws Exception { return db.listTables(connectionId, schema); }
    @Override public List<Map<String, Object>> columns(String connectionId, String schema, String table) throws Exception { return db.listColumns(connectionId, schema, table); }
    @Override public List<String> primaryKeys(String connectionId, String schema, String table) throws Exception { return db.primaryKeys(connectionId, schema, table); }
    @Override public Map<String, Object> tableDetails(String connectionId, String schema, String table) throws Exception { return db.tableDetails(connectionId, schema, table); }
    @Override public Map<String, Object> tableData(String connectionId, String schema, String table, int limit, int offset, String whereClause, List<SqlModels.OrderSpec> orders, List<String> columns) throws Exception {
        return db.tableData(connectionId, schema, table, limit, offset, whereClause, orders, columns);
    }
    @Override public long tableCount(String connectionId, String schema, String table, String whereClause) throws Exception {
        return db.tableCount(connectionId, schema, table, whereClause);
    }
    @Override public Map<String, Object> groupData(String connectionId, String schema, String table, String whereClause, List<String> groupCols, List<SqlModels.AggregateSpec> aggs, int limit) throws Exception {
        return db.groupData(connectionId, schema, table, whereClause, groupCols, aggs, limit);
    }
}
