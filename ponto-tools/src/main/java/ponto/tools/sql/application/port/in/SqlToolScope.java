package ponto.tools.sql.application.port.in;

/** Inbound port registry for the local SQL client. */
public interface SqlToolScope {
    ListConnectionsQuery listConnections();
    ListConnectionsWithSecretsQuery listConnectionsWithSecrets();
    UpsertConnectionUseCase upsertConnection();
    DeleteConnectionUseCase deleteConnection();
    TestConnectionUseCase testConnection();
    ExecuteSqlQueryUseCase executeSqlQuery();
    BrowseSchemaQuery browseSchema();
    EditTableRowUseCase editTableRow();
    ExportQueryResultUseCase exportQueryResult();
    ManageSqlRemoteSyncUseCase manageRemoteSync();
    SqlCompletionQuery sqlCompletion();
}
