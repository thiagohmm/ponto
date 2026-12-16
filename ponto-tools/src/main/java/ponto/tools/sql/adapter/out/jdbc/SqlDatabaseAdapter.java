package ponto.tools.sql.adapter.out.jdbc;

import ponto.tools.sql.adapter.out.storage.SqlStore;
import ponto.tools.sql.application.port.out.SqlDatabasePort;
import ponto.tools.sql.domain.SqlModels;

import java.io.IOException;
import java.util.*;

public final class SqlDatabaseAdapter implements SqlDatabasePort {
    private final SqlStore store;
    private final ConnectionManager connections;
    private final JdbcExecutor executor = new JdbcExecutor();
    private final SchemaBrowser browser = new SchemaBrowser();
    private final EditService edits = new EditService();

    public SqlDatabaseAdapter(SqlStore store) {
        this.store = store;
        this.connections = new ConnectionManager(store);
    }

    private String dbTypeOf(String connId) {
        try {
            Map<String, Object> c = store.get(connId);
            return c == null ? "" : String.valueOf(c.get("type"));
        } catch (IOException e) {
            return "";
        }
    }

    @Override
    public boolean isReadOnly(String connId) {
        try {
            Map<String, Object> c = store.get(connId);
            return c != null && Boolean.TRUE.equals(c.get("readOnly"));
        } catch (IOException e) {
            return false;
        }
    }

    @Override
    public SqlModels.Secrets loadSecrets(String connectionId) {
        ConnectionManager.Secrets s = connections.loadSecrets(connectionId);
        return new SqlModels.Secrets(s.password(), s.sslKeyPassword(), s.sslTrustPassword(),
                s.sshPassword(), s.sshPrivateKey(), s.sshPassphrase());
    }

    @Override
    public Map<String, Object> testDraft(Map<String, Object> draft, SqlModels.Secrets secrets) throws Exception {
        ConnectionManager.Secrets s = new ConnectionManager.Secrets(
                secrets.password(), secrets.sslKeyPassword(), secrets.sslTrustPassword(),
                secrets.sshPassword(), secrets.sshPrivateKey(), secrets.sshPassphrase());
        String type = String.valueOf(draft.getOrDefault("type", ""));
        long start = System.currentTimeMillis();
        return connections.withConnectionConfig(draft, s, conn -> {
            try (var st = conn.createStatement()) {
                st.setQueryTimeout(10);
                st.execute(ConnectionManager.testQuery(type));
            }
            var md = conn.getMetaData();
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("ok", true);
            out.put("product", md == null ? type : md.getDatabaseProductName());
            out.put("version", md == null ? "" : md.getDatabaseProductVersion());
            out.put("elapsedMs", System.currentTimeMillis() - start);
            return out;
        });
    }

    @Override
    public Map<String, Object> testSaved(String connectionId) throws Exception {
        Map<String, Object> c = store.get(connectionId);
        if (c == null) throw new IllegalArgumentException("Conexão não encontrada: " + connectionId);
        return testDraft(c, loadSecrets(connectionId));
    }

    @Override
    public Map<String, Object> executeQuery(String connId, String sql, int maxRows) throws Exception {
        Map<String, Object> cfg = store.get(connId);
        int timeout = cfg != null && cfg.get("queryTimeout") instanceof Number n ? n.intValue() : 0;
        return connections.withConnection(connId, conn -> {
            Map<String, Object> r = executor.execute(conn, sql, null, timeout, maxRows);
            r.put("connectionId", connId);
            return r;
        });
    }

    @Override
    public Map<String, Object> explainQuery(String connId, String sql) throws Exception {
        Map<String, Object> cfg = store.get(connId);
        int timeout = cfg != null && cfg.get("queryTimeout") instanceof Number n ? n.intValue() : 0;
        String dbType = cfg == null ? "" : String.valueOf(cfg.getOrDefault("type", ""));
        return connections.withConnection(connId, conn -> executor.explain(conn, dbType, sql, timeout));
    }

    @Override
    public List<Map<String, Object>> listSchemas(String connId) throws Exception {
        return connections.withConnection(connId, conn -> browser.schemas(conn).stream().map(SchemaBrowser.TreeNode::toMap).toList());
    }

    @Override
    public List<Map<String, Object>> listTables(String connId, String schema) throws Exception {
        return connections.withConnection(connId, conn -> browser.tables(conn, schema).stream().map(SchemaBrowser.TreeNode::toMap).toList());
    }

    @Override
    public List<Map<String, Object>> listColumns(String connId, String schema, String table) throws Exception {
        return connections.withConnection(connId, conn -> browser.columnsRaw(conn, schema, table));
    }

    @Override
    public List<Map<String, Object>> searchObjects(String connId, String prefix, int limit) throws Exception {
        return connections.withConnection(connId,
                conn -> browser.searchObjects(conn, prefix, limit).stream().map(SchemaBrowser.TreeNode::toMap).toList());
    }

    @Override
    public List<String> primaryKeys(String connId, String schema, String table) throws Exception {
        return connections.withConnection(connId, conn -> browser.primaryKeys(conn, schema, table));
    }

    @Override
    public Map<String, Object> tableDetails(String connId, String schema, String table) throws Exception {
        String dbType = dbTypeOf(connId);
        return connections.withConnection(connId, conn -> browser.tableDetails(conn, dbType, schema, table));
    }

    @Override
    public Map<String, Object> tableData(String connId, String schema, String table, int limit, int offset,
                                         String whereClause, List<SqlModels.OrderSpec> orders, List<String> columns) throws Exception {
        String dbType = dbTypeOf(connId);
        List<EditService.OrderSpec> mapped = orders == null ? List.of() : orders.stream()
                .map(o -> new EditService.OrderSpec(o.column(), o.direction())).toList();
        return connections.withConnection(connId, conn -> edits.tableData(conn, dbType, schema, table, limit, offset, whereClause, mapped, columns));
    }

    @Override
    public long tableCount(String connId, String schema, String table, String whereClause) throws Exception {
        String dbType = dbTypeOf(connId);
        return connections.withConnection(connId, conn -> edits.tableCount(conn, dbType, schema, table, whereClause));
    }

    @Override
    public Map<String, Object> groupData(String connId, String schema, String table, String whereClause,
                                         List<String> groupCols, List<SqlModels.AggregateSpec> aggs, int limit) throws Exception {
        String dbType = dbTypeOf(connId);
        List<EditService.AggregateSpec> mapped = aggs == null ? List.of() : aggs.stream()
                .map(a -> new EditService.AggregateSpec(a.func(), a.column())).toList();
        return connections.withConnection(connId, conn -> edits.groupData(conn, dbType, schema, table, whereClause, groupCols, mapped, limit));
    }

    @Override
    public Map<String, Object> batchEdit(String connId, String schema, String table,
                                         List<Map<String, Object>> inserts,
                                         List<Map<String, Object>> updates,
                                         List<Map<String, Object>> deletes,
                                         boolean dryRun) throws Exception {
        String dbType = dbTypeOf(connId);
        if (dryRun) return edits.batchEdit(null, dbType, schema, table, inserts, updates, deletes, true);
        return connections.withConnection(connId, conn -> edits.batchEdit(conn, dbType, schema, table, inserts, updates, deletes, false));
    }

    @Override
    public int insertRow(String connId, String schema, String table, Map<String, Object> row) throws Exception {
        String dbType = dbTypeOf(connId);
        return connections.withConnection(connId, conn -> edits.insert(conn, dbType, schema, table, row));
    }

    @Override
    public int updateRow(String connId, String schema, String table, Map<String, Object> where, Map<String, Object> set) throws Exception {
        String dbType = dbTypeOf(connId);
        return connections.withConnection(connId, conn -> edits.update(conn, dbType, schema, table, where, set));
    }

    @Override
    public int deleteRow(String connId, String schema, String table, Map<String, Object> where) throws Exception {
        String dbType = dbTypeOf(connId);
        return connections.withConnection(connId, conn -> edits.delete(conn, dbType, schema, table, where));
    }
}
