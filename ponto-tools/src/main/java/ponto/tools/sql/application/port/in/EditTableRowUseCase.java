package ponto.tools.sql.application.port.in;

import java.util.List;
import java.util.Map;

public interface EditTableRowUseCase {
    boolean isReadOnly(String connectionId);
    Map<String, Object> batchEdit(String connectionId, String schema, String table,
                                  List<Map<String, Object>> inserts,
                                  List<Map<String, Object>> updates,
                                  List<Map<String, Object>> deletes,
                                  boolean dryRun) throws Exception;
    int insert(String connectionId, String schema, String table, Map<String, Object> row) throws Exception;
    int update(String connectionId, String schema, String table, Map<String, Object> where, Map<String, Object> set) throws Exception;
    int delete(String connectionId, String schema, String table, Map<String, Object> where) throws Exception;
}
