package ponto.tools.sql.application.port.in;

import java.util.Map;

public interface ExecuteSqlQueryUseCase {
    Map<String, Object> execute(String connectionId, String sql, int maxRows) throws Exception;
    Map<String, Object> explain(String connectionId, String sql) throws Exception;
    int defaultMaxRows();
}
