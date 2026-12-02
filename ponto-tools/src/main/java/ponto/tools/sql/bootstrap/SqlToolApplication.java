package ponto.tools.sql.bootstrap;

import ponto.tools.sql.adapter.out.export.ExportServiceAdapter;
import ponto.tools.sql.adapter.out.jdbc.SqlDatabaseAdapter;
import ponto.tools.sql.adapter.out.storage.SqlStore;
import ponto.tools.sql.application.port.in.*;
import ponto.tools.sql.application.usecase.*;

/** Composition Root for the local SQL client. */
public final class SqlToolApplication implements SqlToolScope {
    private final ManageConnectionsInteractor connections;
    private final ExecuteSqlQueryUseCase executeSqlQuery;
    private final BrowseSchemaQuery browseSchema;
    private final EditTableRowUseCase editTableRow;
    private final ExportQueryResultUseCase exportQueryResult;

    public SqlToolApplication(SqlStore store) {
        SqlDatabaseAdapter db = new SqlDatabaseAdapter(store);
        this.connections = new ManageConnectionsInteractor(store, db);
        this.executeSqlQuery = new ExecuteSqlQueryInteractor(db);
        this.browseSchema = new BrowseSchemaInteractor(db);
        this.editTableRow = new EditTableRowInteractor(db);
        this.exportQueryResult = new ExportQueryResultInteractor(new ExportServiceAdapter());
    }

    @Override public ListConnectionsQuery listConnections() { return connections; }
    @Override public UpsertConnectionUseCase upsertConnection() { return connections; }
    @Override public DeleteConnectionUseCase deleteConnection() { return connections; }
    @Override public TestConnectionUseCase testConnection() { return connections; }
    @Override public ExecuteSqlQueryUseCase executeSqlQuery() { return executeSqlQuery; }
    @Override public BrowseSchemaQuery browseSchema() { return browseSchema; }
    @Override public EditTableRowUseCase editTableRow() { return editTableRow; }
    @Override public ExportQueryResultUseCase exportQueryResult() { return exportQueryResult; }
}
