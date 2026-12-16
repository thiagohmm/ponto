package ponto.tools.sql.application.port.out;

import ponto.tools.sql.domain.SqlModels;
import java.util.List;
import java.util.Map;

public interface SqlDatabasePort {
    int DEFAULT_MAX_ROWS = 500;

    SqlModels.Secrets loadSecrets(String connectionId);
    boolean isReadOnly(String connectionId);
    Map<String, Object> testDraft(Map<String, Object> draft, SqlModels.Secrets secrets) throws Exception;
    Map<String, Object> testSaved(String connectionId) throws Exception;
    Map<String, Object> executeQuery(String connectionId, String sql, int maxRows) throws Exception;
    Map<String, Object> explainQuery(String connectionId, String sql) throws Exception;
    List<Map<String, Object>> listSchemas(String connectionId) throws Exception;
    List<Map<String, Object>> listTables(String connectionId, String schema) throws Exception;
    List<Map<String, Object>> listColumns(String connectionId, String schema, String table) throws Exception;
    /** Autocomplete: tables/views matching {@code prefix} (driver-side pattern filter). */
    List<Map<String, Object>> searchObjects(String connectionId, String prefix, int limit) throws Exception;
    List<String> primaryKeys(String connectionId, String schema, String table) throws Exception;
    Map<String, Object> tableDetails(String connectionId, String schema, String table) throws Exception;
    Map<String, Object> tableData(String connectionId, String schema, String table, int limit, int offset,
                                  String whereClause, List<SqlModels.OrderSpec> orders, List<String> columns) throws Exception;
    long tableCount(String connectionId, String schema, String table, String whereClause) throws Exception;
    Map<String, Object> groupData(String connectionId, String schema, String table, String whereClause,
                                  List<String> groupCols, List<SqlModels.AggregateSpec> aggs, int limit) throws Exception;
    Map<String, Object> batchEdit(String connectionId, String schema, String table,
                                  List<Map<String, Object>> inserts,
                                  List<Map<String, Object>> updates,
                                  List<Map<String, Object>> deletes,
                                  boolean dryRun) throws Exception;
    int insertRow(String connectionId, String schema, String table, Map<String, Object> row) throws Exception;
    int updateRow(String connectionId, String schema, String table, Map<String, Object> where, Map<String, Object> set) throws Exception;
    int deleteRow(String connectionId, String schema, String table, Map<String, Object> where) throws Exception;
}
