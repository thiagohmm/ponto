package ponto.tools.sql.adapter.in.web;

import io.javalin.Javalin;
import ponto.tools.sql.application.port.in.SqlToolScope;
import ponto.tools.sql.domain.SqlModels;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** REST API for the local SQL client — depends exclusively on SqlToolScope inbound ports. */
public final class SqlRoutes {
    private final SqlToolScope scope;

    public SqlRoutes(SqlToolScope scope) {
        this.scope = scope;
    }

    @SuppressWarnings("unchecked")
    public void register(Javalin app) {
        app.get("/api/connections", ctx -> {
            try { ctx.json(scope.listConnections().execute()); }
            catch (IOException e) { ctx.status(500).json(Map.of("error", "Falha ao ler conexões.")); }
        });

        app.post("/api/connections", ctx -> {
            try { ctx.json(scope.upsertConnection().execute(ctx.bodyAsClass(Map.class))); }
            catch (Exception e) { ctx.status(400).json(Map.of("error", e.getMessage())); }
        });

        app.put("/api/connections/{id}", ctx -> {
            try {
                Map<String, Object> body = ctx.bodyAsClass(Map.class);
                body.put("id", ctx.pathParam("id"));
                ctx.json(scope.upsertConnection().execute(body));
            } catch (Exception e) { ctx.status(400).json(Map.of("error", e.getMessage())); }
        });

        app.delete("/api/connections/{id}", ctx -> {
            try {
                scope.deleteConnection().execute(ctx.pathParam("id"));
                ctx.json(Map.of("deleted", true));
            } catch (Exception e) { ctx.status(400).json(Map.of("error", e.getMessage())); }
        });

        app.post("/api/connections/test-draft", ctx -> {
            try {
                Map<String, Object> draft = ctx.bodyAsClass(Map.class);
                String id = draft.get("id") == null ? "" : String.valueOf(draft.get("id")).trim();
                SqlModels.Secrets saved = id.isEmpty() ? SqlModels.Secrets.empty() : scope.testConnection().loadSecrets(id);
                SqlModels.Secrets secrets = new SqlModels.Secrets(
                        pickSecret(draft.get("password"), saved.password()),
                        pickSecret(draft.get("sslKeyPassword"), saved.sslKeyPassword()),
                        pickSecret(draft.get("sslTrustPassword"), saved.sslTrustPassword()),
                        pickSecret(draft.get("sshPassword"), saved.sshPassword()),
                        pickSecret(draft.get("sshPrivateKey"), saved.sshPrivateKey()),
                        pickSecret(draft.get("sshPassphrase"), saved.sshPassphrase())
                );
                ctx.json(scope.testConnection().testDraft(draft, secrets));
            } catch (Exception e) {
                ctx.json(Map.of("ok", false, "error", e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()));
            }
        });

        app.post("/api/connections/{id}/test", ctx -> {
            try { ctx.json(scope.testConnection().testSaved(ctx.pathParam("id"))); }
            catch (Exception e) { ctx.json(Map.of("ok", false, "error", e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage())); }
        });

        app.post("/api/execute", ctx -> {
            try {
                Map<String, Object> body = ctx.bodyAsClass(Map.class);
                String connId = String.valueOf(body.getOrDefault("connectionId", ""));
                String sql = String.valueOf(body.getOrDefault("sql", ""));
                int maxRows = body.get("maxRows") instanceof Number n ? n.intValue() : scope.executeSqlQuery().defaultMaxRows();
                ctx.json(scope.executeSqlQuery().execute(connId, sql, maxRows));
            } catch (Exception e) {
                ctx.status(400).json(Map.of("error", e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()));
            }
        });

        app.post("/api/explain", ctx -> {
            try {
                Map<String, Object> body = ctx.bodyAsClass(Map.class);
                String connId = String.valueOf(body.getOrDefault("connectionId", ""));
                String sql = String.valueOf(body.getOrDefault("sql", ""));
                ctx.json(scope.executeSqlQuery().explain(connId, sql));
            } catch (Exception e) {
                ctx.status(400).json(Map.of("error", e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()));
            }
        });

        app.get("/api/schema/{connectionId}/schemas", ctx -> {
            try { ctx.json(Map.of("schemas", scope.browseSchema().schemas(ctx.pathParam("connectionId")))); }
            catch (Exception e) { ctx.status(400).json(Map.of("error", e.getMessage())); }
        });

        app.get("/api/schema/{connectionId}/{schema}/tables", ctx -> {
            try { ctx.json(Map.of("tables", scope.browseSchema().tables(ctx.pathParam("connectionId"), ctx.pathParam("schema")))); }
            catch (Exception e) { ctx.status(400).json(Map.of("error", e.getMessage())); }
        });

        app.get("/api/schema/{connectionId}/{schema}/{table}/columns", ctx -> {
            try { ctx.json(Map.of("columns", scope.browseSchema().columns(ctx.pathParam("connectionId"), ctx.pathParam("schema"), ctx.pathParam("table")))); }
            catch (Exception e) { ctx.status(400).json(Map.of("error", e.getMessage())); }
        });

        app.get("/api/schema/{connectionId}/{schema}/{table}/primary-keys", ctx -> {
            try { ctx.json(Map.of("primaryKeys", scope.browseSchema().primaryKeys(ctx.pathParam("connectionId"), ctx.pathParam("schema"), ctx.pathParam("table")))); }
            catch (Exception e) { ctx.status(400).json(Map.of("error", e.getMessage())); }
        });

        app.get("/api/schema/{connectionId}/{schema}/{table}/details", ctx -> {
            try { ctx.json(scope.browseSchema().tableDetails(ctx.pathParam("connectionId"), ctx.pathParam("schema"), ctx.pathParam("table"))); }
            catch (Exception e) { ctx.status(400).json(Map.of("error", e.getMessage())); }
        });

        app.post("/api/table-data", ctx -> {
            try {
                Map<String, Object> body = ctx.bodyAsClass(Map.class);
                String connId = String.valueOf(body.getOrDefault("connectionId", ""));
                String schema = String.valueOf(body.getOrDefault("schema", ""));
                String table = String.valueOf(body.getOrDefault("table", ""));
                int limit = body.get("limit") instanceof Number n ? n.intValue() : 100;
                int offset = body.get("offset") instanceof Number n ? n.intValue() : 0;
                String where = body.get("where") == null ? null : String.valueOf(body.get("where"));
                List<SqlModels.OrderSpec> orderBy = parseOrderBy(body.get("orderBy"));
                List<String> columns = body.get("columns") instanceof List<?> list
                        ? list.stream().map(String::valueOf).toList() : List.of();
                ctx.json(scope.browseSchema().tableData(connId, schema, table, limit, offset, where, orderBy, columns));
            } catch (Exception e) { ctx.status(400).json(Map.of("error", e.getMessage())); }
        });

        app.post("/api/table-data/count", ctx -> {
            try {
                Map<String, Object> body = ctx.bodyAsClass(Map.class);
                String connId = String.valueOf(body.getOrDefault("connectionId", ""));
                String schema = String.valueOf(body.getOrDefault("schema", ""));
                String table = String.valueOf(body.getOrDefault("table", ""));
                String where = body.get("where") == null ? null : String.valueOf(body.get("where"));
                ctx.json(Map.of("count", scope.browseSchema().tableCount(connId, schema, table, where)));
            } catch (Exception e) { ctx.status(400).json(Map.of("error", e.getMessage())); }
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
                        ? list.stream().map(String::valueOf).toList() : List.of();
                List<SqlModels.AggregateSpec> aggregates = parseAggregates(body.get("aggregates"));
                ctx.json(scope.browseSchema().groupData(connId, schema, table, where, groupBy, aggregates, limit));
            } catch (Exception e) { ctx.status(400).json(Map.of("error", e.getMessage())); }
        });

        app.post("/api/edit/batch", ctx -> {
            try {
                Map<String, Object> body = ctx.bodyAsClass(Map.class);
                String connId = String.valueOf(body.getOrDefault("connectionId", ""));
                boolean dryRun = Boolean.TRUE.equals(body.get("dryRun"));
                if (!dryRun && scope.editTableRow().isReadOnly(connId)) {
                    ctx.status(403).json(Map.of("error", "Conexão marcada como somente leitura."));
                    return;
                }
                String schema = String.valueOf(body.getOrDefault("schema", ""));
                String table = String.valueOf(body.getOrDefault("table", ""));
                List<Map<String, Object>> inserts = (List<Map<String, Object>>) body.getOrDefault("inserts", List.of());
                List<Map<String, Object>> updates = (List<Map<String, Object>>) body.getOrDefault("updates", List.of());
                List<Map<String, Object>> deletes = (List<Map<String, Object>>) body.getOrDefault("deletes", List.of());
                ctx.json(scope.editTableRow().batchEdit(connId, schema, table, inserts, updates, deletes, dryRun));
            } catch (Exception e) { ctx.status(400).json(Map.of("error", e.getMessage())); }
        });

        app.post("/api/edit/update", ctx -> {
            try {
                Map<String, Object> body = ctx.bodyAsClass(Map.class);
                String connId = String.valueOf(body.getOrDefault("connectionId", ""));
                if (scope.editTableRow().isReadOnly(connId)) { ctx.status(403).json(Map.of("error", "Conexão marcada como somente leitura.")); return; }
                int count = scope.editTableRow().update(connId,
                        String.valueOf(body.getOrDefault("schema", "")),
                        String.valueOf(body.getOrDefault("table", "")),
                        (Map<String, Object>) body.getOrDefault("where", Map.of()),
                        (Map<String, Object>) body.getOrDefault("set", Map.of()));
                ctx.json(Map.of("updated", count));
            } catch (Exception e) { ctx.status(400).json(Map.of("error", e.getMessage())); }
        });

        app.post("/api/edit/insert", ctx -> {
            try {
                Map<String, Object> body = ctx.bodyAsClass(Map.class);
                String connId = String.valueOf(body.getOrDefault("connectionId", ""));
                if (scope.editTableRow().isReadOnly(connId)) { ctx.status(403).json(Map.of("error", "Conexão marcada como somente leitura.")); return; }
                int count = scope.editTableRow().insert(connId,
                        String.valueOf(body.getOrDefault("schema", "")),
                        String.valueOf(body.getOrDefault("table", "")),
                        (Map<String, Object>) body.getOrDefault("row", Map.of()));
                ctx.json(Map.of("inserted", count));
            } catch (Exception e) { ctx.status(400).json(Map.of("error", e.getMessage())); }
        });

        app.post("/api/edit/delete", ctx -> {
            try {
                Map<String, Object> body = ctx.bodyAsClass(Map.class);
                String connId = String.valueOf(body.getOrDefault("connectionId", ""));
                if (scope.editTableRow().isReadOnly(connId)) { ctx.status(403).json(Map.of("error", "Conexão marcada como somente leitura.")); return; }
                int count = scope.editTableRow().delete(connId,
                        String.valueOf(body.getOrDefault("schema", "")),
                        String.valueOf(body.getOrDefault("table", "")),
                        (Map<String, Object>) body.getOrDefault("where", Map.of()));
                ctx.json(Map.of("deleted", count));
            } catch (Exception e) { ctx.status(400).json(Map.of("error", e.getMessage())); }
        });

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

                String contentType = switch (format) {
                    case "csv" -> "text/csv; charset=utf-8";
                    case "tsv" -> "text/tab-separated-values; charset=utf-8";
                    case "json" -> "application/json; charset=utf-8";
                    case "sql" -> "application/sql; charset=utf-8";
                    case "markdown", "md" -> "text/markdown; charset=utf-8";
                    case "html" -> "text/html; charset=utf-8";
                    case "xml" -> "application/xml; charset=utf-8";
                    default -> null;
                };
                if (contentType == null) {
                    ctx.status(400).json(Map.of("error", "Formato não suportado: " + format));
                    return;
                }
                String ext = "markdown".equals(format) ? "md" : format;
                String rendered = scope.exportQueryResult().execute(format, labels, rows, delimiter, includeHeader, dbType, schema, table);
                ctx.contentType(contentType);
                ctx.header("Content-Disposition", "attachment; filename=\"" + baseName + "." + ext + "\"");
                ctx.result(rendered);
            } catch (Exception e) {
                ctx.status(400).json(Map.of("error", e.getMessage()));
            }
        });
    }

    private static List<SqlModels.OrderSpec> parseOrderBy(Object raw) {
        if (!(raw instanceof List<?> list)) return List.of();
        List<SqlModels.OrderSpec> out = new ArrayList<>();
        for (Object item : list) {
            if (item instanceof Map<?, ?> m) {
                Object col = m.get("column");
                Object dir = m.get("direction");
                if (col != null && !String.valueOf(col).isBlank()) {
                    out.add(new SqlModels.OrderSpec(String.valueOf(col), dir == null ? "ASC" : String.valueOf(dir)));
                }
            }
        }
        return out;
    }

    private static List<SqlModels.AggregateSpec> parseAggregates(Object raw) {
        if (!(raw instanceof List<?> list)) return List.of();
        List<SqlModels.AggregateSpec> out = new ArrayList<>();
        for (Object item : list) {
            if (item instanceof Map<?, ?> m) {
                String fn = m.get("func") == null ? "COUNT" : String.valueOf(m.get("func"));
                String col = m.get("column") == null ? "*" : String.valueOf(m.get("column"));
                out.add(new SqlModels.AggregateSpec(fn, col));
            }
        }
        return out;
    }

    private static String pickSecret(Object draftVal, String savedVal) {
        if (draftVal != null) {
            String s = String.valueOf(draftVal);
            if (!s.isBlank()) return s;
        }
        return savedVal == null ? "" : savedVal;
    }
}
