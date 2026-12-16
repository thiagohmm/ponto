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
        app.get("/api/remote", ctx -> {
            try {
                Map<String, Object> cfg = scope.manageRemoteSync().getConfig();
                Map<String, Object> out = new java.util.LinkedHashMap<>();
                out.put("url", cfg.getOrDefault("url", ""));
                out.put("user", cfg.getOrDefault("user", ""));
                String pw = String.valueOf(cfg.getOrDefault("password", ""));
                out.put("password", pw.isEmpty() ? "" : "********");
                out.put("hasPassword", !pw.isEmpty());
                out.put("companyId", cfg.getOrDefault("companyId", 1));
                out.put("enabled", cfg.getOrDefault("enabled", false));
                out.put("configured", scope.manageRemoteSync().isConfigured(cfg));
                out.put("configPath", scope.manageRemoteSync().configPath());
                ctx.json(out);
            } catch (Exception e) {
                ctx.status(500).json(Map.of("error", e.getMessage()));
            }
        });

        app.put("/api/remote", ctx -> {
            try {
                Map<String, Object> body = ctx.bodyAsClass(Map.class);
                if (body == null) { ctx.status(400).json(Map.of("error", "Corpo inválido.")); return; }
                Map<String, Object> cur = scope.manageRemoteSync().getConfig();
                String url = str(body.get("url"), String.valueOf(cur.getOrDefault("url", "")));
                String user = str(body.get("user"), String.valueOf(cur.getOrDefault("user", "")));
                String password = str(body.get("password"), String.valueOf(cur.getOrDefault("password", "")));
                if ("********".equals(password)) password = String.valueOf(cur.getOrDefault("password", ""));
                int companyId = body.get("companyId") instanceof Number n ? n.intValue() : (int) num(cur.get("companyId"), 1);
                boolean enabled = body.get("enabled") == null ? Boolean.TRUE.equals(cur.get("enabled")) : Boolean.TRUE.equals(body.get("enabled"));
                Map<String, Object> cfg = new java.util.LinkedHashMap<>();
                cfg.put("url", url);
                cfg.put("user", user);
                cfg.put("password", password);
                cfg.put("companyId", companyId);
                cfg.put("enabled", enabled);
                Map<String, Object> saved = scope.manageRemoteSync().saveConfig(cfg);
                Map<String, Object> out = new java.util.LinkedHashMap<>();
                out.put("url", saved.get("url"));
                out.put("user", saved.get("user"));
                out.put("hasPassword", !String.valueOf(saved.getOrDefault("password", "")).isEmpty());
                out.put("companyId", saved.get("companyId"));
                out.put("enabled", saved.get("enabled"));
                out.put("configured", scope.manageRemoteSync().isConfigured(saved));
                out.put("ok", true);
                ctx.json(out);
            } catch (Exception e) {
                ctx.status(400).json(Map.of("error", e.getMessage() == null ? "Falha ao salvar." : e.getMessage()));
            }
        });

        app.post("/api/remote/pull", ctx -> {
            try {
                Map<String, Object> cfg = scope.manageRemoteSync().getConfig();
                if (!scope.manageRemoteSync().isConfigured(cfg)) {
                    ctx.status(400).json(Map.of("error", "Configure URL, usuário e senha do Ponto (aba Sync)."));
                    return;
                }
                Map<String, Object> remoteData = scope.manageRemoteSync().pull();
                @SuppressWarnings("unchecked")
                List<Map<String, Object>> remoteConns = (List<Map<String, Object>>) remoteData.getOrDefault("connections", List.of());
                Map<String, Object> saved = mergeRemoteConnections(remoteConns);
                saved.put("synced", true);
                saved.put("source", "remote");
                ctx.json(saved);
            } catch (Exception e) {
                ctx.status(502).json(Map.of("error", e.getMessage() == null ? "Falha no pull." : e.getMessage()));
            }
        });

        app.post("/api/remote/push", ctx -> {
            try {
                Map<String, Object> cfg = scope.manageRemoteSync().getConfig();
                if (!scope.manageRemoteSync().isConfigured(cfg)) {
                    ctx.status(400).json(Map.of("error", "Configure URL, usuário e senha do Ponto (aba Sync)."));
                    return;
                }
                // Get connections with their secrets for encryption
                List<Map<String, Object>> conns = scope.listConnectionsWithSecrets().listWithSecrets();
                Map<String, Object> local = new java.util.LinkedHashMap<>();
                local.put("connections", conns);
                local.put("revision", scope.listConnections().execute().get("revision"));
                // The SqlRemoteSync.pushInternal will encrypt secrets automatically
                Map<String, Object> pushed = scope.manageRemoteSync().push(local);
                pushed.put("synced", true);
                ctx.json(pushed);
            } catch (Exception e) {
                ctx.status(502).json(Map.of("error", e.getMessage() == null ? "Falha no push." : e.getMessage()));
            }
        });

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

        // Editor autocomplete: tables/views + columns of a table, ranked by what was typed.
        app.post("/api/completion", ctx -> {
            try {
                Map<String, Object> body = ctx.bodyAsClass(Map.class);
                String connId = str(body.get("connectionId"), "");
                String prefix = str(body.get("prefix"), "");
                String schema = body.get("schema") == null ? null : str(body.get("schema"), "");
                String table = body.get("table") == null ? null : str(body.get("table"), "");
                int limit = (int) num(body.get("limit"), 60);
                ctx.json(scope.sqlCompletion().complete(connId, prefix,
                        (schema == null || schema.isBlank()) ? null : schema,
                        (table == null || table.isBlank()) ? null : table, limit));
            } catch (Exception e) { ctx.status(400).json(Map.of("error", e.getMessage())); }
        });

        // Drops the completion metadata cache for a connection (after DDL or reconnect).
        app.post("/api/completion/invalidate", ctx -> {
            try {
                Map<String, Object> body = ctx.bodyAsClass(Map.class);
                scope.sqlCompletion().invalidate(str(body.get("connectionId"), ""));
                ctx.json(Map.of("ok", true));
            } catch (Exception e) { ctx.status(400).json(Map.of("error", e.getMessage())); }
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

    private Map<String, Object> mergeRemoteConnections(List<Map<String, Object>> remoteConns) throws IOException {
        Map<String, Object> result = new java.util.LinkedHashMap<>();
        result.put("synced", true);
        result.put("imported", remoteConns.size());
        for (Map<String, Object> remoteConn : remoteConns) {
            if (remoteConn == null) continue;
            // The pullInternal already decrypted secrets — pass them to upsertConnection
            // so they get stored in the OS keychain (or chmod-600 fallback).
            try {
                scope.upsertConnection().execute(remoteConn);
            } catch (Exception e) { }
        }
        result.put("connections", scope.listConnections().execute().get("connections"));
        return result;
    }

    private static String str(Object o, String d) {
        return o == null ? d : String.valueOf(o);
    }

    private static long num(Object o, long d) {
        if (o instanceof Number n) return n.longValue();
        if (o == null) return d;
        try { return Long.parseLong(String.valueOf(o)); } catch (NumberFormatException e) { return d; }
    }

    private static String pickSecret(Object draftVal, String savedVal) {
        if (draftVal != null) {
            String s = String.valueOf(draftVal);
            if (!s.isBlank()) return s;
        }
        return savedVal == null ? "" : savedVal;
    }
}
