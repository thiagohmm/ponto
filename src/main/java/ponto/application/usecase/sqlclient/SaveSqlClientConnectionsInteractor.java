package ponto.application.usecase.sqlclient;

import ponto.application.port.in.sqlclient.SaveSqlClientConnectionsUseCase;
import ponto.application.port.out.SqlClientCollectionRepository;
import java.util.Map;

public final class SaveSqlClientConnectionsInteractor implements SaveSqlClientConnectionsUseCase {
    private final SqlClientCollectionRepository repo;
    public SaveSqlClientConnectionsInteractor(SqlClientCollectionRepository repo) { this.repo = repo; }
    @Override public Map<String, Object> execute(String blobJson) { return repo.save(blobJson); }
}
