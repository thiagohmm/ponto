package ponto.tools.sql.application.port.in;

import ponto.tools.sql.domain.SqlModels;
import java.util.List;
import java.util.Map;

public interface BrowseSchemaQuery {
    List<Map<String, Object>> schemas(String connectionId) throws Exception;
    List<Map<String, Object>> tables(String connectionId, String schema) throws Exception;
    List<Map<String, Object>> columns(String connectionId, String schema, String table) throws Exception;
    List<String> primaryKeys(String connectionId, String schema, String table) throws Exception;
    Map<String, Object> tableDetails(String connectionId, String schema, String table) throws Exception;
    Map<String, Object> tableData(String connectionId, String schema, String table, int limit, int offset,
                                  String whereClause, List<SqlModels.OrderSpec> orders, List<String> columns) throws Exception;
    long tableCount(String connectionId, String schema, String table, String whereClause) throws Exception;
    Map<String, Object> groupData(String connectionId, String schema, String table, String whereClause,
                                  List<String> groupCols, List<SqlModels.AggregateSpec> aggs, int limit) throws Exception;
}
