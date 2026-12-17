package ponto.bootstrap;

import ponto.application.port.in.sqlclient.*;
import ponto.application.port.out.SqlClientCollectionRepository;
import ponto.application.usecase.sqlclient.*;

/** Composition root for the SQL client connections context. */
final class SqlClientWiring {

    private final GetSqlClientConnectionsQuery getSqlClientConnections;
    private final SaveSqlClientConnectionsUseCase saveSqlClientConnections;

    SqlClientWiring(SqlClientCollectionRepository repo) {
        this.getSqlClientConnections = new GetSqlClientConnectionsInteractor(repo);
        this.saveSqlClientConnections = new SaveSqlClientConnectionsInteractor(repo);
    }

    GetSqlClientConnectionsQuery getSqlClientConnections() { return getSqlClientConnections; }
    SaveSqlClientConnectionsUseCase saveSqlClientConnections() { return saveSqlClientConnections; }
}
