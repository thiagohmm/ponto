package ponto.tools.sql.application.usecase;

import ponto.tools.sql.application.port.in.ExecuteSqlQueryUseCase;
import ponto.tools.sql.application.port.out.SqlDatabasePort;

import java.util.Map;

public final class ExecuteSqlQueryInteractor implements ExecuteSqlQueryUseCase {
    private final SqlDatabasePort db;
    public ExecuteSqlQueryInteractor(SqlDatabasePort db) { this.db = db; }
    @Override public int defaultMaxRows() { return SqlDatabasePort.DEFAULT_MAX_ROWS; }
    @Override public Map<String, Object> execute(String connectionId, String sql, int maxRows) throws Exception {
        if (connectionId == null || connectionId.isBlank()) throw new IllegalArgumentException("connectionId obrigatório.");
        return db.executeQuery(connectionId, sql, maxRows);
    }
    @Override public Map<String, Object> explain(String connectionId, String sql) throws Exception {
        if (connectionId == null || connectionId.isBlank()) throw new IllegalArgumentException("connectionId obrigatório.");
        return db.explainQuery(connectionId, sql);
    }
}
