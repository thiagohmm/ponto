package ponto.tools.sql.bootstrap;

import ponto.tools.sql.adapter.out.export.ExportServiceAdapter;
import ponto.tools.sql.adapter.out.http.SqlRemoteSync;
import ponto.tools.sql.adapter.out.jdbc.SqlDatabaseAdapter;
import ponto.tools.sql.adapter.out.storage.SqlStore;
import ponto.tools.sql.application.port.in.*;
import ponto.tools.sql.application.port.out.SqlRemoteSyncPort;
import ponto.tools.sql.application.usecase.*;

/** Composition Root for the local SQL client. */
public final class SqlToolApplication implements SqlToolScope {
    private final ManageConnectionsInteractor connections;
    private final ExecuteSqlQueryUseCase executeSqlQuery;
    private final BrowseSchemaQuery browseSchema;
    private final EditTableRowUseCase editTableRow;
    private final ExportQueryResultUseCase exportQueryResult;
    private final SqlRemoteSyncInteractor manageRemoteSync;
    private final SqlCompletionInteractor sqlCompletion;

    public SqlToolApplication(SqlStore store) {
        this(store, new SqlRemoteSync(store.path().getParent()));
    }

    public SqlToolApplication(SqlStore store, SqlRemoteSyncPort remoteSync) {
        SqlDatabaseAdapter db = new SqlDatabaseAdapter(store);
        this.connections = new ManageConnectionsInteractor(store, db);
        this.executeSqlQuery = new ExecuteSqlQueryInteractor(db);
        this.browseSchema = new BrowseSchemaInteractor(db);
        this.editTableRow = new EditTableRowInteractor(db);
        this.exportQueryResult = new ExportQueryResultInteractor(new ExportServiceAdapter());
        this.manageRemoteSync = new SqlRemoteSyncInteractor(remoteSync);
        this.sqlCompletion = new SqlCompletionInteractor(db);
    }

    @Override public ListConnectionsQuery listConnections() { return connections; }
    @Override public ListConnectionsWithSecretsQuery listConnectionsWithSecrets() { return connections; }
    @Override public UpsertConnectionUseCase upsertConnection() { return connections; }
    @Override public DeleteConnectionUseCase deleteConnection() { return connections; }
    @Override public TestConnectionUseCase testConnection() { return connections; }
    @Override public ExecuteSqlQueryUseCase executeSqlQuery() { return executeSqlQuery; }
    @Override public BrowseSchemaQuery browseSchema() { return browseSchema; }
    @Override public EditTableRowUseCase editTableRow() { return editTableRow; }
    @Override public ExportQueryResultUseCase exportQueryResult() { return exportQueryResult; }
    @Override public ManageSqlRemoteSyncUseCase manageRemoteSync() { return manageRemoteSync; }
    @Override public SqlCompletionQuery sqlCompletion() { return sqlCompletion; }
}
