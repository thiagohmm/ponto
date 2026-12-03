package ponto.application.usecase.sqlclient;

import ponto.application.port.in.sqlclient.GetSqlClientConnectionsQuery;
import ponto.application.port.out.SqlClientCollectionRepository;
import java.util.Map;

public final class GetSqlClientConnectionsInteractor implements GetSqlClientConnectionsQuery {
    private final SqlClientCollectionRepository repo;
    public GetSqlClientConnectionsInteractor(SqlClientCollectionRepository repo) { this.repo = repo; }
    @Override public Map<String, Object> execute() { return repo.load(); }
}
