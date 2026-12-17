package ponto.application.port.in.sqlclient;

/** Inbound ports for the SQL client connections context. */
public interface SqlClientScope {
    GetSqlClientConnectionsQuery getSqlClientConnections();
    SaveSqlClientConnectionsUseCase saveSqlClientConnections();
}
