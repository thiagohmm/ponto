package ponto.tools.sql.adapter.out.jdbc;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Row-level querying, filtering, sorting, grouping, counting, and transactional CRUD
 * on a table. Editing is done through generated SQL using quoted identifiers and
 * bound parameters.
 */
public final class EditService {

    private static final Set<String> ALLOWED_AGG = Set.of("COUNT", "SUM", "AVG", "MIN", "MAX");

    public static String quoteIdent(String type, String name) {
        String t = type == null ? "" : type.toUpperCase();
        String safe = name == null ? "" : name;
        return switch (t) {
            case "MYSQL" -> "`" + safe.replace("`", "``") + "`";
            case "SQLSERVER" -> "[" + safe.replace("]", "]]") + "]";
            default -> "\"" + safe.replace("\"", "\"\"") + "\"";
        };
    }

    public static String schemaPrefix(String type, String schema, String table) {
        if (schema == null || schema.isBlank()) {
            return quoteIdent(type, table);
        }
        return quoteIdent(type, schema) + "." + quoteIdent(type, table);
    }

    public record OrderSpec(String column, String direction) { }

    public record AggregateSpec(String func, String column) { }

    /** Backward-compatible overload. */
    public Map<String, Object> tableData(Connection conn, String dbType, String schema, String table,
                                          int limit, int offset) throws SQLException {
        return tableData(conn, dbType, schema, table, limit, offset, null, List.of(), List.of());
    }

    /**
     * Fetch rows of a table with optional WHERE filter, multi-column ORDER BY,
     * column projection, limit, and offset. Fetches limit+1 rows to report hasMore accurately.
     */
    public Map<String, Object> tableData(Connection conn, String dbType, String schema, String table,
                                          int limit, int offset, String whereClause,
                                          List<OrderSpec> orderBy, List<String> selectedColumns) throws SQLException {
        SchemaBrowser sb = new SchemaBrowser();
        List<Map<String, Object>> cols = sb.columnsRaw(conn, schema, table);
        List<String> pk = sb.primaryKeys(conn, schema, table);
        Set<String> pkSet = Set.copyOf(pk);
        for (Map<String, Object> c : cols) {
            c.put("primaryKey", pkSet.contains(String.valueOf(c.get("name"))));
        }

        List<String> allColNames = cols.stream().map(c -> (String) c.get("name")).toList();
        List<String> colNames;
        if (selectedColumns != null && !selectedColumns.isEmpty()) {
            Set<String> valid = Set.copyOf(allColNames);
            colNames = selectedColumns.stream().filter(valid::contains).toList();
            if (colNames.isEmpty()) colNames = allColNames;
        } else {
            colNames = allColNames;
        }

        int lim = Math.min(Math.max(limit, 1), 2000);
        int off = Math.max(offset, 0);

        String sql = buildTableDataSql(dbType, schema, table, colNames, pk, whereClause, orderBy, lim + 1, off);

        try (Statement st = conn.createStatement()) {
            boolean rs = st.execute(sql);
            Map<String, Object> out = new LinkedHashMap<>();
            List<Map<String, Object>> rows = new ArrayList<>();
            boolean hasMore = false;
            if (rs) {
                try (ResultSet r = st.getResultSet()) {
                    ResultSetMetaData rmd = r.getMetaData();
                    int colCount = rmd.getColumnCount();
                    while (r.next()) {
                        if (rows.size() >= lim) {
                            hasMore = true;
                            break;
                        }
                        Map<String, Object> row = new LinkedHashMap<>();
                        for (int i = 1; i <= colCount; i++) {
                            String label = rmd.getColumnLabel(i);
                            row.put(label, JdbcExecutor.plainValue(r, i));
                        }
                        rows.add(row);
                    }
                }
            }
            out.put("rows", rows);
            out.put("rowCount", rows.size());
            out.put("hasMore", hasMore);
            out.put("columns", colNames);
            out.put("columnMeta", cols);
            out.put("primaryKeys", pk);
            out.put("executedSql", buildTableDataSql(dbType, schema, table, colNames, pk, whereClause, orderBy, lim, off));
            out.put("truncated", hasMore);
            return out;
        }
    }

    /** Builds the dialect-specific SELECT with optional WHERE, ORDER BY, and pagination. */
    static String buildTableDataSql(String dbType, String schema, String table,
                                    List<String> colNames, List<String> pk,
                                    String whereClause, List<OrderSpec> orderBy,
                                    int limit, int offset) {
        String q = colNames.isEmpty()
                ? "*"
                : String.join(", ", colNames.stream().map(n -> quoteIdent(dbType, n)).toList());
        StringBuilder sql = new StringBuilder();
        sql.append("SELECT ").append(q).append(" FROM ").append(schemaPrefix(dbType, schema, table));

        if (whereClause != null && !whereClause.isBlank()) {
            sql.append(" WHERE ").append(whereClause.trim());
        }

        List<String> orderParts = new ArrayList<>();
        if (orderBy != null && !orderBy.isEmpty()) {
            for (OrderSpec o : orderBy) {
                if (o.column() == null || o.column().isBlank()) continue;
                String dir = "DESC".equalsIgnoreCase(o.direction()) ? "DESC" : "ASC";
                orderParts.add(quoteIdent(dbType, o.column()) + " " + dir);
            }
        }
        if (orderParts.isEmpty() && pk != null && !pk.isEmpty()) {
            for (String c : pk) {
                orderParts.add(quoteIdent(dbType, c) + " ASC");
            }
        }

        String type = dbType == null ? "" : dbType.toUpperCase();
        if (!orderParts.isEmpty()) {
            sql.append(" ORDER BY ").append(String.join(", ", orderParts));
        } else if (type.equals("SQLSERVER")) {
            // SQL Server requires an ORDER BY clause whenever OFFSET/FETCH is used
            sql.append(" ORDER BY (SELECT NULL)");
        }

        if (type.equals("SQLSERVER") || type.equals("ORACLE")) {
            sql.append(" OFFSET ").append(offset).append(" ROWS FETCH NEXT ").append(limit).append(" ROWS ONLY");
        } else {
            sql.append(" LIMIT ").append(limit).append(" OFFSET ").append(offset);
        }
        return sql.toString();
    }

    /** Exact row count with optional WHERE filter (CloudBeaver "Calculate row count"). */
    public long tableCount(Connection conn, String dbType, String schema, String table, String whereClause)
            throws SQLException {
        StringBuilder sql = new StringBuilder();
        sql.append("SELECT COUNT(*) FROM ").append(schemaPrefix(dbType, schema, table));
        if (whereClause != null && !whereClause.isBlank()) {
            sql.append(" WHERE ").append(whereClause.trim());
        }
        try (Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery(sql.toString())) {
            return rs.next() ? rs.getLong(1) : 0L;
        }
    }

    /** Server-side GROUP BY aggregation for CloudBeaver Grouping Panel. */
    public Map<String, Object> groupData(Connection conn, String dbType, String schema, String table,
                                         String whereClause, List<String> groupBy,
                                         List<AggregateSpec> aggregates, int limit) throws SQLException {
        if (groupBy == null || groupBy.isEmpty()) {
            throw new IllegalArgumentException("Selecione ao menos uma coluna para agrupar.");
        }
        int lim = Math.min(Math.max(limit, 1), 1000);
        String sql = buildGroupSql(dbType, schema, table, whereClause, groupBy, aggregates, lim);

        try (Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery(sql)) {
            ResultSetMetaData rmd = rs.getMetaData();
            int colCount = rmd.getColumnCount();
            List<String> labels = new ArrayList<>();
            for (int i = 1; i <= colCount; i++) labels.add(rmd.getColumnLabel(i));
            List<Map<String, Object>> rows = new ArrayList<>();
            while (rs.next()) {
                Map<String, Object> row = new LinkedHashMap<>();
                for (int i = 1; i <= colCount; i++) {
                    row.put(labels.get(i - 1), JdbcExecutor.plainValue(rs, i));
                }
                rows.add(row);
            }
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("columns", labels);
            out.put("rows", rows);
            out.put("rowCount", rows.size());
            out.put("executedSql", sql);
            return out;
        }
    }

    static String buildGroupSql(String dbType, String schema, String table,
                                String whereClause, List<String> groupBy,
                                List<AggregateSpec> aggregates, int limit) {
        List<String> selectParts = new ArrayList<>();
        List<String> groupParts = new ArrayList<>();
        for (String col : groupBy) {
            String q = quoteIdent(dbType, col);
            selectParts.add(q);
            groupParts.add(q);
        }
        List<AggregateSpec> aggs = (aggregates == null || aggregates.isEmpty())
                ? List.of(new AggregateSpec("COUNT", "*"))
                : aggregates;
        for (AggregateSpec agg : aggs) {
            String fn = agg.func() == null ? "COUNT" : agg.func().toUpperCase().trim();
            if (!ALLOWED_AGG.contains(fn)) {
                throw new IllegalArgumentException("Função de agregação não suportada: " + fn);
            }
            String colExpr = (agg.column() == null || agg.column().isBlank() || "*".equals(agg.column().trim()))
                    ? "*"
                    : quoteIdent(dbType, agg.column().trim());
            String alias = fn.toLowerCase() + ("*".equals(colExpr) ? "_rows" : "_" + agg.column().trim());
            selectParts.add(fn + "(" + colExpr + ") AS " + quoteIdent(dbType, alias));
        }
        StringBuilder sql = new StringBuilder();
        sql.append("SELECT ").append(String.join(", ", selectParts))
                .append(" FROM ").append(schemaPrefix(dbType, schema, table));
        if (whereClause != null && !whereClause.isBlank()) {
            sql.append(" WHERE ").append(whereClause.trim());
        }
        sql.append(" GROUP BY ").append(String.join(", ", groupParts));
        sql.append(" ORDER BY ").append(selectParts.size()).append(" DESC");

        String type = dbType == null ? "" : dbType.toUpperCase();
        if (type.equals("SQLSERVER") || type.equals("ORACLE")) {
            sql.append(" OFFSET 0 ROWS FETCH NEXT ").append(limit).append(" ROWS ONLY");
        } else {
            sql.append(" LIMIT ").append(limit);
        }
        return sql.toString();
    }

    /**
     * Transactional batch commit of staged inserts, updates, and deletes (CloudBeaver Save / Script Preview).
     * When dryRun is true, returns the generated SQL script without modifying the database.
     */
    @SuppressWarnings("unchecked")
    public Map<String, Object> batchEdit(Connection conn, String dbType, String schema, String table,
                                         List<Map<String, Object>> inserts,
                                         List<Map<String, Object>> updates,
                                         List<Map<String, Object>> deletes,
                                         boolean dryRun) throws SQLException {
        List<String> previewSql = new ArrayList<>();
        if (inserts != null) {
            for (Map<String, Object> row : inserts) {
                if (row == null || row.isEmpty()) continue;
                previewSql.add(previewInsertSql(dbType, schema, table, row));
            }
        }
        if (updates != null) {
            for (Map<String, Object> upd : updates) {
                Map<String, Object> where = (Map<String, Object>) upd.getOrDefault("where", Map.of());
                Map<String, Object> set = (Map<String, Object>) upd.getOrDefault("set", Map.of());
                if (where.isEmpty()) throw new IllegalArgumentException("WHERE vazio em atualização em lote.");
                if (set.isEmpty()) continue;
                previewSql.add(previewUpdateSql(dbType, schema, table, where, set));
            }
        }
        if (deletes != null) {
            for (Map<String, Object> del : deletes) {
                Map<String, Object> where = del.containsKey("where")
                        ? (Map<String, Object>) del.get("where")
                        : del;
                if (where == null || where.isEmpty()) throw new IllegalArgumentException("WHERE vazio em exclusão em lote.");
                previewSql.add(previewDeleteSql(dbType, schema, table, where));
            }
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("sql", previewSql);
        if (dryRun) {
            out.put("dryRun", true);
            out.put("inserted", 0);
            out.put("updated", 0);
            out.put("deleted", 0);
            return out;
        }

        boolean prevAutoCommit = conn.getAutoCommit();
        conn.setAutoCommit(false);
        int insertedCount = 0;
        int updatedCount = 0;
        int deletedCount = 0;
        try {
            if (inserts != null) {
                for (Map<String, Object> row : inserts) {
                    if (row == null || row.isEmpty()) continue;
                    insertedCount += insert(conn, dbType, schema, table, row);
                }
            }
            if (updates != null) {
                for (Map<String, Object> upd : updates) {
                    Map<String, Object> where = (Map<String, Object>) upd.getOrDefault("where", Map.of());
                    Map<String, Object> set = (Map<String, Object>) upd.getOrDefault("set", Map.of());
                    if (set.isEmpty()) continue;
                    updatedCount += update(conn, dbType, schema, table, where, set);
                }
            }
            if (deletes != null) {
                for (Map<String, Object> del : deletes) {
                    Map<String, Object> where = del.containsKey("where")
                            ? (Map<String, Object>) del.get("where")
                            : del;
                    deletedCount += delete(conn, dbType, schema, table, where);
                }
            }
            conn.commit();
        } catch (Exception e) {
            try { conn.rollback(); } catch (SQLException ignored) { }
            if (e instanceof SQLException se) throw se;
            throw new SQLException(e.getMessage(), e);
        } finally {
            try { conn.setAutoCommit(prevAutoCommit); } catch (SQLException ignored) { }
        }

        out.put("dryRun", false);
        out.put("inserted", insertedCount);
        out.put("updated", updatedCount);
        out.put("deleted", deletedCount);
        return out;
    }

    static String previewInsertSql(String dbType, String schema, String table, Map<String, Object> row) {
        List<String> cols = new ArrayList<>(row.keySet());
        return "INSERT INTO " + schemaPrefix(dbType, schema, table)
                + " (" + String.join(", ", cols.stream().map(c -> quoteIdent(dbType, c)).toList()) + ")"
                + " VALUES (" + String.join(", ", cols.stream().map(c -> sqlLiteral(row.get(c))).toList()) + ");";
    }

    static String previewUpdateSql(String dbType, String schema, String table,
                                   Map<String, Object> where, Map<String, Object> set) {
        List<String> setParts = new ArrayList<>();
        for (var e : set.entrySet()) {
            setParts.add(quoteIdent(dbType, e.getKey()) + " = " + sqlLiteral(e.getValue()));
        }
        List<String> whereParts = new ArrayList<>();
        for (var e : where.entrySet()) {
            if (e.getValue() == null) whereParts.add(quoteIdent(dbType, e.getKey()) + " IS NULL");
            else whereParts.add(quoteIdent(dbType, e.getKey()) + " = " + sqlLiteral(e.getValue()));
        }
        return "UPDATE " + schemaPrefix(dbType, schema, table)
                + " SET " + String.join(", ", setParts)
                + " WHERE " + String.join(" AND ", whereParts) + ";";
    }

    static String previewDeleteSql(String dbType, String schema, String table, Map<String, Object> where) {
        List<String> whereParts = new ArrayList<>();
        for (var e : where.entrySet()) {
            if (e.getValue() == null) whereParts.add(quoteIdent(dbType, e.getKey()) + " IS NULL");
            else whereParts.add(quoteIdent(dbType, e.getKey()) + " = " + sqlLiteral(e.getValue()));
        }
        return "DELETE FROM " + schemaPrefix(dbType, schema, table)
                + " WHERE " + String.join(" AND ", whereParts) + ";";
    }

    public static String sqlLiteral(Object v) {
        if (v == null) return "NULL";
        if (v instanceof Number || v instanceof Boolean) return String.valueOf(v);
        return "'" + String.valueOf(v).replace("'", "''") + "'";
    }

    /**
     * Updates one row matching all WHERE column/value pairs. The SET map holds
     * only the columns to change. Returns the affected row count.
     */
    public int update(Connection conn, String dbType, String schema, String table,
                      Map<String, Object> where, Map<String, Object> set) throws SQLException {
        if (where.isEmpty()) throw new IllegalArgumentException("WHERE vazio — edição recusada.");
        if (set.isEmpty()) throw new IllegalArgumentException("SET vazio.");
        Map<String, Integer> colTypes = columnTypes(conn, schema, table);
        set = coerceRow(set, colTypes);
        where = coerceRow(where, colTypes);

        StringBuilder sql = new StringBuilder();
        sql.append("UPDATE ").append(schemaPrefix(dbType, schema, table)).append(" SET ");
        List<String> setParts = new ArrayList<>();
        List<Object> params = new ArrayList<>();
        List<Integer> paramTypes = new ArrayList<>();
        for (Map.Entry<String, Object> e : set.entrySet()) {
            setParts.add(quoteIdent(dbType, e.getKey()) + " = ?");
            params.add(e.getValue());
            paramTypes.add(colTypes.getOrDefault(e.getKey(), Types.VARCHAR));
        }
        sql.append(String.join(", ", setParts)).append(" WHERE ");
        List<String> whereParts = new ArrayList<>();
        for (Map.Entry<String, Object> e : where.entrySet()) {
            if (e.getValue() == null) {
                whereParts.add(quoteIdent(dbType, e.getKey()) + " IS NULL");
            } else {
                whereParts.add(quoteIdent(dbType, e.getKey()) + " = ?");
                params.add(e.getValue());
                paramTypes.add(colTypes.getOrDefault(e.getKey(), Types.VARCHAR));
            }
        }
        sql.append(String.join(" AND ", whereParts));

        try (PreparedStatement ps = conn.prepareStatement(sql.toString())) {
            for (int i = 0; i < params.size(); i++) {
                setParam(ps, i + 1, params.get(i), paramTypes.get(i));
            }
            return ps.executeUpdate();
        }
    }

    /** Deletes the row matching all WHERE pairs. Returns affected row count. */
    public int delete(Connection conn, String dbType, String schema, String table,
                      Map<String, Object> where) throws SQLException {
        if (where.isEmpty()) throw new IllegalArgumentException("WHERE vazio — exclusão recusada.");
        Map<String, Integer> colTypes = columnTypes(conn, schema, table);
        where = coerceRow(where, colTypes);
        StringBuilder sql = new StringBuilder();
        sql.append("DELETE FROM ").append(schemaPrefix(dbType, schema, table)).append(" WHERE ");
        List<String> whereParts = new ArrayList<>();
        List<Object> params = new ArrayList<>();
        List<Integer> paramTypes = new ArrayList<>();
        for (Map.Entry<String, Object> e : where.entrySet()) {
            if (e.getValue() == null) {
                whereParts.add(quoteIdent(dbType, e.getKey()) + " IS NULL");
            } else {
                whereParts.add(quoteIdent(dbType, e.getKey()) + " = ?");
                params.add(e.getValue());
                paramTypes.add(colTypes.getOrDefault(e.getKey(), Types.VARCHAR));
            }
        }
        sql.append(String.join(" AND ", whereParts));
        try (PreparedStatement ps = conn.prepareStatement(sql.toString())) {
            for (int i = 0; i < params.size(); i++) {
                setParam(ps, i + 1, params.get(i), paramTypes.get(i));
            }
            return ps.executeUpdate();
        }
    }

    /**
     * Inserts a new row. Returns the affected row count (usually 1).
     * String values are coerced to the column's numeric/boolean type.
     */
    public int insert(Connection conn, String dbType, String schema, String table,
                      Map<String, Object> row) throws SQLException {
        if (row.isEmpty()) throw new IllegalArgumentException("Linha vazia.");
        Map<String, Integer> colTypes = columnTypes(conn, schema, table);
        row = coerceRow(row, colTypes);
        List<String> cols = new ArrayList<>(row.keySet());
        String sql = "INSERT INTO " + schemaPrefix(dbType, schema, table)
                + " (" + String.join(", ", cols.stream().map(c -> quoteIdent(dbType, c)).toList())
                + ") VALUES (" + String.join(", ", cols.stream().map(c -> "?").toList()) + ")";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            int p = 1;
            for (Map.Entry<String, Object> e : row.entrySet()) {
                setParam(ps, p++, e.getValue(), colTypes.getOrDefault(e.getKey(), Types.VARCHAR));
            }
            return ps.executeUpdate();
        }
    }

    private static Map<String, Integer> columnTypes(Connection conn, String schema, String table) throws SQLException {
        var md = conn.getMetaData();
        var rs = md.getColumns(conn.getCatalog(), schema, table, "%");
        Map<String, Integer> out = new HashMap<>();
        try {
            while (rs.next()) out.put(rs.getString("COLUMN_NAME"), rs.getInt("DATA_TYPE"));
        } finally { rs.close(); }
        return out;
    }

    private static Map<String, Object> coerceRow(Map<String, Object> row, Map<String, Integer> types) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (var e : row.entrySet()) {
            Object v = e.getValue();
            Integer type = types.get(e.getKey());
            if (v == null) {
                out.put(e.getKey(), null);
            } else if (v instanceof String s && type != null) {
                if (s.isEmpty() && isNonStringType(type)) {
                    out.put(e.getKey(), null);
                } else {
                    String trimmed = s.trim();
                    try {
                        if (type == Types.INTEGER || type == Types.SMALLINT || type == Types.TINYINT
                                || type == Types.BIGINT || type == Types.NUMERIC || type == Types.DECIMAL) {
                            if (trimmed.contains(".") || trimmed.contains("e") || trimmed.contains("E"))
                                out.put(e.getKey(), Double.parseDouble(trimmed));
                            else out.put(e.getKey(), Long.parseLong(trimmed));
                        } else if (type == Types.FLOAT || type == Types.REAL || type == Types.DOUBLE) {
                            out.put(e.getKey(), Double.parseDouble(trimmed));
                        } else if (type == Types.BOOLEAN || type == Types.BIT) {
                            out.put(e.getKey(), trimmed.equalsIgnoreCase("true") || trimmed.equals("1") || trimmed.equalsIgnoreCase("yes"));
                        } else {
                            out.put(e.getKey(), v);
                        }
                    } catch (NumberFormatException ignored) {
                        out.put(e.getKey(), v);
                    }
                }
            } else {
                out.put(e.getKey(), v);
            }
        }
        return out;
    }

    private static boolean isNonStringType(int sqlType) {
        return sqlType != Types.VARCHAR && sqlType != Types.CHAR && sqlType != Types.LONGVARCHAR
                && sqlType != Types.NVARCHAR && sqlType != Types.NCHAR && sqlType != Types.CLOB;
    }

    private static void setParam(PreparedStatement ps, int i, Object v, int sqlType) throws SQLException {
        if (v == null) {
            ps.setNull(i, sqlType == 0 ? Types.VARCHAR : sqlType);
        } else if (v instanceof Boolean b) {
            ps.setBoolean(i, b);
        } else if (v instanceof Integer || v instanceof Long) {
            ps.setLong(i, ((Number) v).longValue());
        } else if (v instanceof Double || v instanceof Float) {
            ps.setDouble(i, ((Number) v).doubleValue());
        } else {
            ps.setString(i, String.valueOf(v));
        }
    }
}
