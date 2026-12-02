package ponto.sql;

import io.javalin.Javalin;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * REST API for the local SQL client. All routes are served under /api/* and
 * guarded by the per-process token (see SecurityGuard).
 */
public final class SqlRoutes {

    private final SqlStore store;
    private final ConnectionManager connections;
    private final JdbcExecutor executor = new JdbcExecutor();
    private final SchemaBrowser browser = new SchemaBrowser();
    private final EditService edits = new EditService();

    public SqlRoutes(SqlStore store) {
        this.store = store;
        this.connections = new ConnectionManager(store);
    }

    @SuppressWarnings("unchecked")
    public void register(Javalin app) {

        // ---- connections ----
        app.get("/api/connections", ctx -> {
            try {
                ctx.json(Map.of("connections", store.connections(), "revision", store.revision()));
            } catch (IOException e) {
                ctx.status(500).json(Map.of("error", "Falha ao ler conexões."));
            }
        });

        app.post("/api/connections", ctx -> {
            try {
                Map<String, Object> c = ctx.bodyAsClass(Map.class);
                ctx.json(store.upsert(c));
            } catch (Exception e) {
                ctx.status(400).json(Map.of("error", e.getMessage()));
            }
        });

        app.put("/api/connections/{id}", ctx -> {
            try {
                Map<String, Object> body = ctx.bodyAsClass(Map.class);
                body.put("id", ctx.pathParam("id"));
                ctx.json(store.upsert(body));
            } catch (Exception e) {
                ctx.status(400).json(Map.of("error", e.getMessage()));
            }
        });

        app.delete("/api/connections/{id}", ctx -> {
            try {
                store.delete(ctx.pathParam("id"));
                ctx.json(Map.of("deleted", true));
            } catch (Exception e) {
                ctx.status(400).json(Map.of("error", e.getMessage()));
            }
        });

        app.post("/api/connections/test-draft", ctx -> {
            try {
                Map<String, Object> draft = ctx.bodyAsClass(Map.class);
                String id = draft.get("id") == null ? "" : String.valueOf(draft.get("id")).trim();
                ConnectionManager.Secrets saved = id.isEmpty() ? ConnectionManager.Secrets.empty() : connections.loadSecrets(id);
                ConnectionManager.Secrets secrets = new ConnectionManager.Secrets(
                        pickSecret(draft.get("password"), saved.password()),
                        pickSecret(draft.get("sslKeyPassword"), saved.sslKeyPassword()),
                        pickSecret(draft.get("sslTrustPassword"), saved.sslTrustPassword()),
                        pickSecret(draft.get("sshPassword"), saved.sshPassword()),
                        pickSecret(draft.get("sshPrivateKey"), saved.sshPrivateKey()),
                        pickSecret(draft.get("sshPassphrase"), saved.sshPassphrase())
                );
                String type = String.valueOf(draft.getOrDefault("type", ""));
                Map<String, Object> out = runTest(draft, secrets, type);
                ctx.json(out);
            } catch (Exception e) {
                ctx.json(Map.of("ok", false, "error", e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()));
            }
        });

        app.post("/api/connections/{id}/test", ctx -> {
            try {
                String id = ctx.pathParam("id");
                Map<String, Object> c = store.get(id);
                if (c == null) throw new IllegalArgumentException("Conexão não encontrada: " + id);
                Map<String, Object> out = runTest(c, connections.loadSecrets(id), String.valueOf(c.getOrDefault("type", "")));
                ctx.json(out);
            } catch (Exception e) {
                ctx.json(Map.of("ok", false, "error", e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()));
            }
        });

        // ---- execute & explain ----
        app.post("/api/execute", ctx -> {
            try {
                Map<String, Object> body = ctx.bodyAsClass(Map.class);
                String connId = String.valueOf(body.getOrDefault("connectionId", ""));
                String sql = String.valueOf(body.getOrDefault("sql", ""));
                int maxRows = body.get("maxRows") instanceof Number n ? n.intValue() : JdbcExecutor.DEFAULT_MAX_ROWS;
                if (connId.isBlank()) throw new IllegalArgumentException("connectionId obrigatório.");
                Map<String, Object> cfg = store.get(connId);
                int timeout = cfg != null && cfg.get("queryTimeout") instanceof Number n ? n.intValue() : 0;
                Map<String, Object> result = connections.withConnection(connId, conn -> {
                    Map<String, Object> r = executor.execute(conn, sql, null, timeout, maxRows);
                    r.put("connectionId", connId);
                    return r;
                });
                ctx.json(result);
            } catch (Exception e) {
                ctx.status(400).json(Map.of("error", e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()));
            }
        });

        app.post("/api/explain", ctx -> {
            try {
                Map<String, Object> body = ctx.bodyAsClass(Map.class);
                String connId = String.valueOf(body.getOrDefault("connectionId", ""));
                String sql = String.valueOf(body.getOrDefault("sql", ""));
                if (connId.isBlank()) throw new IllegalArgumentException("connectionId obrigatório.");
                Map<String, Object> cfg = store.get(connId);
                int timeout = cfg != null && cfg.get("queryTimeout") instanceof Number n ? n.intValue() : 0;
                String dbType = cfg == null ? "" : String.valueOf(cfg.getOrDefault("type", ""));
                Map<String, Object> result = connections.withConnection(connId,
                        conn -> executor.explain(conn, dbType, sql, timeout));
                ctx.json(result);
            } catch (Exception e) {
                ctx.status(400).json(Map.of("error", e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()));
            }
        });

        // ---- schema browsing ----
        app.get("/api/schema/{connectionId}/schemas", ctx -> {
            try {
                List<Map<String, Object>> schemas = connections.withConnection(
                        ctx.pathParam("connectionId"), conn -> browser.schemas(conn).stream()
                                .map(SchemaBrowser.TreeNode::toMap).toList());
                ctx.json(Map.of("schemas", schemas));
            } catch (Exception e) {
                ctx.status(400).json(Map.of("error", e.getMessage()));
            }
        });

        app.get("/api/schema/{connectionId}/{schema}/tables", ctx -> {
            try {
                String schema = ctx.pathParam("schema");
                List<Map<String, Object>> tables = connections.withConnection(
                        ctx.pathParam("connectionId"), conn -> browser.tables(conn, schema).stream()
                                .map(SchemaBrowser.TreeNode::toMap).toList());
                ctx.json(Map.of("tables", tables));
            } catch (Exception e) {
                ctx.status(400).json(Map.of("error", e.getMessage()));
            }
        });

        app.get("/api/schema/{connectionId}/{schema}/{table}/columns", ctx -> {
            try {
                List<Map<String, Object>> cols = connections.withConnection(
                        ctx.pathParam("connectionId"),
                        conn -> browser.columnsRaw(conn, ctx.pathParam("schema"), ctx.pathParam("table")));
                ctx.json(Map.of("columns", cols));
            } catch (Exception e) {
                ctx.status(400).json(Map.of("error", e.getMessage()));
            }
        });

        app.get("/api/schema/{connectionId}/{schema}/{table}/primary-keys", ctx -> {
            try {
                List<String> pk = connections.withConnection(
                        ctx.pathParam("connectionId"),
                        conn -> browser.primaryKeys(conn, ctx.pathParam("schema"), ctx.pathParam("table")));
                ctx.json(Map.of("primaryKeys", pk));
            } catch (Exception e) {
                ctx.status(400).json(Map.of("error", e.getMessage()));
            }
        });

        app.get("/api/schema/{connectionId}/{schema}/{table}/details", ctx -> {
            try {
                String connId = ctx.pathParam("connectionId");
                String dbType = dbTypeOf(connId);
                Map<String, Object> details = connections.withConnection(
                        connId,
                        conn -> browser.tableDetails(conn, dbType, ctx.pathParam("schema"), ctx.pathParam("table")));
                ctx.json(details);
            } catch (Exception e) {
                ctx.status(400).json(Map.of("error", e.getMessage()));
            }
        });

        // ---- table data, count, grouping & editing ----
        app.post("/api/table-data", ctx -> {
            try {
                Map<String, Object> body = ctx.bodyAsClass(Map.class);
                String connId = String.valueOf(body.getOrDefault("connectionId", ""));
                String schema = String.valueOf(body.getOrDefault("schema", ""));
                String table = String.valueOf(body.getOrDefault("table", ""));
                int limit = body.get("limit") instanceof Number n ? n.intValue() : 100;
                int offset = body.get("offset") instanceof Number n ? n.intValue() : 0;
                String where = body.get("where") == null ? null : String.valueOf(body.get("where"));
                List<EditService.OrderSpec> orderBy = parseOrderBy(body.get("orderBy"));
                List<String> columns = body.get("columns") instanceof List<?> list
                        ? list.stream().map(String::valueOf).toList()
                        : List.of();
                String dbType = dbTypeOf(connId);
                Map<String, Object> data = connections.withConnection(connId,
                        conn -> edits.tableData(conn, dbType, schema, table, limit, offset, where, orderBy, columns));
                ctx.json(data);
            } catch (Exception e) {
                ctx.status(400).json(Map.of("error", e.getMessage()));
            }
        });

        app.post("/api/table-data/count", ctx -> {
            try {
                Map<String, Object> body = ctx.bodyAsClass(Map.class);
                String connId = String.valueOf(body.getOrDefault("connectionId", ""));
                String schema = String.valueOf(body.getOrDefault("schema", ""));
                String table = String.valueOf(body.getOrDefault("table", ""));
                String where = body.get("where") == null ? null : String.valueOf(body.get("where"));
                String dbType = dbTypeOf(connId);
                long count = connections.withConnection(connId,
                        conn -> edits.tableCount(conn, dbType, schema, table, where));
                ctx.json(Map.of("count", count));
            } catch (Exception e) {
                ctx.status(400).json(Map.of("error", e.getMessage()));
            }
        });

        app.post("/api/table-data/group", ctx -> {
            try {
                Map<String, Object> body = ctx.bodyAsClass(Map.class);
                String connId = String.valueOf(body.getOrDefault("connectionId", ""));
                String schema = String.valueOf(body.getOrDefault("schema", ""));
                String table = String.valueOf(body.getOrDefault("table", ""));
                String where = body.get("where") == null ? null : String.valueOf(body.get("where"));
                int limit = body.get("limit") instanceof Number n ? n.intValue() : 200;
                List<String> groupBy = body.get("groupBy") instanceof List<?> list
                        ? list.stream().map(String::valueOf).toList()
                        : List.of();
                List<EditService.AggregateSpec> aggregates = parseAggregates(body.get("aggregates"));
                String dbType = dbTypeOf(connId);
                Map<String, Object> res = connections.withConnection(connId,
                        conn -> edits.groupData(conn, dbType, schema, table, where, groupBy, aggregates, limit));
                ctx.json(res);
            } catch (Exception e) {
                ctx.status(400).json(Map.of("error", e.getMessage()));
            }
        });

        app.post("/api/edit/batch", ctx -> {
            try {
                Map<String, Object> body = ctx.bodyAsClass(Map.class);
                String connId = String.valueOf(body.getOrDefault("connectionId", ""));
                boolean dryRun = Boolean.TRUE.equals(body.get("dryRun"));
                if (!dryRun && isReadOnly(connId)) {
                    ctx.status(403).json(Map.of("error", "Conexão marcada como somente leitura."));
                    return;
                }
                String schema = String.valueOf(body.getOrDefault("schema", ""));
                String table = String.valueOf(body.getOrDefault("table", ""));
                List<Map<String, Object>> inserts = (List<Map<String, Object>>) body.getOrDefault("inserts", List.of());
                List<Map<String, Object>> updates = (List<Map<String, Object>>) body.getOrDefault("updates", List.of());
                List<Map<String, Object>> deletes = (List<Map<String, Object>>) body.getOrDefault("deletes", List.of());
                String dbType = dbTypeOf(connId);
                if (dryRun) {
                    ctx.json(edits.batchEdit(null, dbType, schema, table, inserts, updates, deletes, true));
                    return;
                }
                Map<String, Object> res = connections.withConnection(connId,
                        conn -> edits.batchEdit(conn, dbType, schema, table, inserts, updates, deletes, false));
                ctx.json(res);
            } catch (Exception e) {
                ctx.status(400).json(Map.of("error", e.getMessage()));
            }
        });

        app.post("/api/edit/update", ctx -> {
            try {
                Map<String, Object> body = ctx.bodyAsClass(Map.class);
                String connId = String.valueOf(body.getOrDefault("connectionId", ""));
                if (isReadOnly(connId)) { ctx.status(403).json(Map.of("error", "Conexão marcada como somente leitura.")); return; }
                String schema = String.valueOf(body.getOrDefault("schema", ""));
                String table = String.valueOf(body.getOrDefault("table", ""));
                Map<String, Object> where = (Map<String, Object>) body.getOrDefault("where", Map.of());
                Map<String, Object> set = (Map<String, Object>) body.getOrDefault("set", Map.of());
                String dbType = dbTypeOf(connId);
                int count = connections.withConnection(connId,
                        conn -> edits.update(conn, dbType, schema, table, where, set));
                ctx.json(Map.of("updated", count));
            } catch (Exception e) {
                ctx.status(400).json(Map.of("error", e.getMessage()));
            }
        });

        app.post("/api/edit/insert", ctx -> {
            try {
                Map<String, Object> body = ctx.bodyAsClass(Map.class);
                String connId = String.valueOf(body.getOrDefault("connectionId", ""));
                if (isReadOnly(connId)) { ctx.status(403).json(Map.of("error", "Conexão marcada como somente leitura.")); return; }
                String schema = String.valueOf(body.getOrDefault("schema", ""));
                String table = String.valueOf(body.getOrDefault("table", ""));
                Map<String, Object> row = (Map<String, Object>) body.getOrDefault("row", Map.of());
                String dbType = dbTypeOf(connId);
                int count = connections.withConnection(connId,
                        conn -> edits.insert(conn, dbType, schema, table, row));
                ctx.json(Map.of("inserted", count));
            } catch (Exception e) {
                ctx.status(400).json(Map.of("error", e.getMessage()));
            }
        });

        app.post("/api/edit/delete", ctx -> {
            try {
                Map<String, Object> body = ctx.bodyAsClass(Map.class);
                String connId = String.valueOf(body.getOrDefault("connectionId", ""));
                if (isReadOnly(connId)) { ctx.status(403).json(Map.of("error", "Conexão marcada como somente leitura.")); return; }
                String schema = String.valueOf(body.getOrDefault("schema", ""));
                String table = String.valueOf(body.getOrDefault("table", ""));
                Map<String, Object> where = (Map<String, Object>) body.getOrDefault("where", Map.of());
                String dbType = dbTypeOf(connId);
                int count = connections.withConnection(connId,
                        conn -> edits.delete(conn, dbType, schema, table, where));
                ctx.json(Map.of("deleted", count));
            } catch (Exception e) {
                ctx.status(400).json(Map.of("error", e.getMessage()));
            }
        });

        // ---- export (stateless: takes labels + rows + options from the client) ----
        app.post("/api/export", ctx -> {
            try {
                Map<String, Object> body = ctx.bodyAsClass(Map.class);
                String format = String.valueOf(body.getOrDefault("format", "csv")).toLowerCase();
                List<String> labels = (List<String>) body.getOrDefault("labels", List.of());
                List<Map<String, Object>> rows = (List<Map<String, Object>>) body.getOrDefault("rows", List.of());
                String delimiter = body.get("delimiter") == null ? "," : String.valueOf(body.get("delimiter"));
                boolean includeHeader = body.get("includeHeader") == null || Boolean.TRUE.equals(body.get("includeHeader"));
                String dbType = body.get("dbType") == null ? "POSTGRESQL" : String.valueOf(body.get("dbType"));
                String schema = body.get("schema") == null ? "" : String.valueOf(body.get("schema"));
                String table = body.get("table") == null ? "resultado" : String.valueOf(body.get("table"));
                String baseName = table.replaceAll("[^A-Za-z0-9_.-]", "_");
                if (baseName.isBlank()) baseName = "resultado";

                switch (format) {
                    case "csv" -> {
                        ctx.contentType("text/csv; charset=utf-8");
                        ctx.header("Content-Disposition", "attachment; filename=\"" + baseName + ".csv\"");
                        ctx.result(ExportService.delimited(labels, rows, delimiter, includeHeader));
                    }
                    case "tsv" -> {
                        ctx.contentType("text/tab-separated-values; charset=utf-8");
                        ctx.header("Content-Disposition", "attachment; filename=\"" + baseName + ".tsv\"");
                        ctx.result(ExportService.tsv(labels, rows, includeHeader));
                    }
                    case "json" -> {
                        ctx.contentType("application/json; charset=utf-8");
                        ctx.header("Content-Disposition", "attachment; filename=\"" + baseName + ".json\"");
                        ctx.result(new String(ExportService.json(labels, rows), StandardCharsets.UTF_8));
                    }
                    case "sql" -> {
                        ctx.contentType("application/sql; charset=utf-8");
                        ctx.header("Content-Disposition", "attachment; filename=\"" + baseName + ".sql\"");
                        ctx.result(ExportService.sqlInsert(labels, rows, dbType, schema, table));
                    }
                    case "markdown", "md" -> {
                        ctx.contentType("text/markdown; charset=utf-8");
                        ctx.header("Content-Disposition", "attachment; filename=\"" + baseName + ".md\"");
                        ctx.result(ExportService.markdown(labels, rows));
                    }
                    case "html" -> {
                        ctx.contentType("text/html; charset=utf-8");
                        ctx.header("Content-Disposition", "attachment; filename=\"" + baseName + ".html\"");
                        ctx.result(ExportService.html(labels, rows, table));
                    }
                    case "xml" -> {
                        ctx.contentType("application/xml; charset=utf-8");
                        ctx.header("Content-Disposition", "attachment; filename=\"" + baseName + ".xml\"");
                        ctx.result(ExportService.xml(labels, rows));
                    }
                    default -> ctx.status(400).json(Map.of("error", "Formato não suportado: " + format));
                }
            } catch (Exception e) {
                ctx.status(400).json(Map.of("error", e.getMessage()));
            }
        });
    }

    @SuppressWarnings("unchecked")
    private static List<EditService.OrderSpec> parseOrderBy(Object raw) {
        if (!(raw instanceof List<?> list)) return List.of();
        List<EditService.OrderSpec> out = new ArrayList<>();
        for (Object item : list) {
            if (item instanceof Map<?, ?> m) {
                Object col = m.get("column");
                Object dir = m.get("direction");
                if (col != null && !String.valueOf(col).isBlank()) {
                    out.add(new EditService.OrderSpec(String.valueOf(col), dir == null ? "ASC" : String.valueOf(dir)));
                }
            }
        }
        return out;
    }

    private static List<EditService.AggregateSpec> parseAggregates(Object raw) {
        if (!(raw instanceof List<?> list)) return List.of();
        List<EditService.AggregateSpec> out = new ArrayList<>();
        for (Object item : list) {
            if (item instanceof Map<?, ?> m) {
                String fn = m.get("func") == null ? "COUNT" : String.valueOf(m.get("func"));
                String col = m.get("column") == null ? "*" : String.valueOf(m.get("column"));
                out.add(new EditService.AggregateSpec(fn, col));
            }
        }
        return out;
    }

    private Map<String, Object> runTest(Map<String, Object> cfg, ConnectionManager.Secrets secrets, String type) throws Exception {
        long start = System.currentTimeMillis();
        return connections.withConnectionConfig(cfg, secrets, conn -> {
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

    private static String pickSecret(Object draftVal, String savedVal) {
        if (draftVal != null) {
            String s = String.valueOf(draftVal);
            if (!s.isBlank()) return s;
        }
        return savedVal == null ? "" : savedVal;
    }

    private boolean isReadOnly(String connId) {
        try {
            Map<String, Object> c = store.get(connId);
            return c != null && Boolean.TRUE.equals(c.get("readOnly"));
        } catch (IOException e) {
            return false;
        }
    }

    private String dbTypeOf(String connId) {
        try {
            Map<String, Object> c = store.get(connId);
            return c == null ? "" : String.valueOf(c.get("type"));
        } catch (IOException e) {
            return "";
        }
    }
}
