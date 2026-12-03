package ponto.tools.sql.application.usecase;

import ponto.tools.sql.application.port.in.*;
import ponto.tools.sql.application.port.out.SqlDatabasePort;
import ponto.tools.sql.application.port.out.SqlProfileStorePort;
import ponto.tools.sql.domain.SqlModels;

import java.io.IOException;
import java.util.Map;

public final class ManageConnectionsInteractor
        implements ListConnectionsQuery, ListConnectionsWithSecretsQuery, UpsertConnectionUseCase, DeleteConnectionUseCase, TestConnectionUseCase {
    private final SqlProfileStorePort store;
    private final SqlDatabasePort db;

    public ManageConnectionsInteractor(SqlProfileStorePort store, SqlDatabasePort db) {
        this.store = store;
        this.db = db;
    }

    @Override
    public Map<String, Object> execute() throws IOException {
        return Map.of("connections", store.connections(), "revision", store.revision());
    }

    @Override
    public java.util.List<Map<String, Object>> listWithSecrets() throws IOException {
        return store.connectionsWithSecrets();
    }

    @Override
    public Map<String, Object> execute(Map<String, Object> connection) throws IOException {
        return store.upsert(connection);
    }

    @Override
    public void execute(String id) throws IOException {
        store.delete(id);
    }

    @Override public SqlModels.Secrets loadSecrets(String connectionId) { return db.loadSecrets(connectionId); }
    @Override public Map<String, Object> testDraft(Map<String, Object> draft, SqlModels.Secrets secrets) throws Exception { return db.testDraft(draft, secrets); }
    @Override public Map<String, Object> testSaved(String connectionId) throws Exception { return db.testSaved(connectionId); }
}
