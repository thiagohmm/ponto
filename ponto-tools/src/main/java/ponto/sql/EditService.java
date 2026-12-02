package ponto.sql;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Types;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Row-level CRUD on a table. Editing is done through generated SQL using
 * quoted identifiers and bound parameters.
 */
public final class EditService {

    static String quoteIdent(String type, String name) {
        String t = type.toUpperCase();
        String safe = name.replace("\"", "\"\"").replace("`", "``");
        return switch (t) {
            case "MYSQL" -> "`" + safe.replace("`", "``") + "`";
            case "SQLSERVER" -> "[" + safe.replace("]", "]]") + "]";
            default -> "\"" + safe + "\"";
        };
    }

    static String schemaPrefix(String type, String schema, String table) {
        return quoteIdent(type, schema) + "." + quoteIdent(type, table);
    }

    /** Fetch rows of a table as plain values. */
    public Map<String, Object> tableData(Connection conn, String dbType, String schema, String table,
                                          int limit, int offset) throws SQLException {
        SchemaBrowser sb = new SchemaBrowser();
        List<Map<String, Object>> cols = sb.columnsRaw(conn, schema, table);
        List<String> colNames = cols.stream().map(c -> (String) c.get("name")).toList();
        String q = String.join(", ", colNames.stream().map(n -> quoteIdent(dbType, n)).toList());
        // stable row order: primary key columns
        List<String> pk = new SchemaBrowser().primaryKeys(conn, schema, table);
        StringBuilder sql = new StringBuilder();
        sql.append("SELECT ").append(q).append(" FROM ").append(schemaPrefix(dbType, schema, table));
        if (!pk.isEmpty()) {
            sql.append(" ORDER BY ").append(String.join(", ", pk.stream().map(c -> quoteIdent(dbType, c)).toList()));
        }
        int lim = Math.min(Math.max(limit, 1), 2000);
        int off = Math.max(offset, 0);
        // dialect-specific paging
        String type = dbType.toUpperCase();
        if (type.equals("MYSQL") || type.equals("SQLSERVER") || type.equals("POSTGRESQL") || type.equals("ORACLE")) {
            if (type.equals("SQLSERVER")) {
                sql.append(" ORDER BY 1 ").append("OFFSET ").append(off).append(" ROWS FETCH NEXT ").append(lim).append(" ROWS ONLY");
            } else if (type.equals("ORACLE")) {
                sql.append(" OFFSET ").append(off).append(" ROWS FETCH NEXT ").append(lim).append(" ROWS ONLY");
            } else {
                sql.append(" LIMIT ").append(lim).append(" OFFSET ").append(off);
            }
        }

        var st = conn.createStatement();
        try {
            boolean rs = st.execute(sql.toString());
            Map<String, Object> out = new LinkedHashMap<>();
            if (rs) {
                try (ResultSet r = st.getResultSet()) {
                    List<Map<String, Object>> rows = new ArrayList<>();
                    while (r.next()) {
                        Map<String, Object> row = new LinkedHashMap<>();
                        for (int i = 1; i <= r.getMetaData().getColumnCount(); i++) {
                            String label = r.getMetaData().getColumnLabel(i);
                            row.put(label, JdbcExecutor.plainValue(r, i));
                        }
                        rows.add(row);
                    }
                    out.put("rows", rows);
                    out.put("rowCount", rows.size());
                }
            }
            out.put("columns", colNames);
            out.put("truncated", false);
            return out;
        } finally {
            try { st.close(); } catch (SQLException ignored) { }
        }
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
        String sql = "UPDATE " + schemaPrefix(dbType, schema, table) + " SET ";
        List<String> setParts = new ArrayList<>();
        for (Map.Entry<String, Object> e : set.entrySet()) {
            setParts.add(quoteIdent(dbType, e.getKey()) + " = ?");
        }
        sql += String.join(", ", setParts);
        sql += " WHERE ";
        List<String> whereParts = new ArrayList<>();
        for (String c : where.keySet()) whereParts.add(quoteIdent(dbType, c) + " = ?");
        sql += String.join(" AND ", whereParts);

        var ps = conn.prepareStatement(sql);
        try {
            int p = 1;
            for (Object v : set.values()) {
                setParam(ps, p++, v);
            }
            for (Object v : where.values()) {
                setParam(ps, p++, v);
            }
            return ps.executeUpdate();
        } finally {
            try { ps.close(); } catch (SQLException ignored) { }
        }
    }

    /** Deletes the row matching all WHERE pairs. Returns affected row count. */
    public int delete(Connection conn, String dbType, String schema, String table,
                      Map<String, Object> where) throws SQLException {
        if (where.isEmpty()) throw new IllegalArgumentException("WHERE vazio — exclusão recusada.");
        where = coerceRow(where, columnTypes(conn, schema, table));
        String sql = "DELETE FROM " + schemaPrefix(dbType, schema, table) + " WHERE ";
        List<String> whereParts = new ArrayList<>();
        for (String c : where.keySet()) whereParts.add(quoteIdent(dbType, c) + " = ?");
        sql += String.join(" AND ", whereParts);
        var ps = conn.prepareStatement(sql);
        try {
            int p = 1;
            for (Object v : where.values()) setParam(ps, p++, v);
            return ps.executeUpdate();
        } finally {
            try { ps.close(); } catch (SQLException ignored) { }
        }
    }

    /**
     * Inserts a new row. Returns the auto-generated key count (usually 1).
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
        var ps = conn.prepareStatement(sql);
        try {
            int p = 1;
            for (Object v : row.values()) setParam(ps, p++, v);
            return ps.executeUpdate();
        } finally {
            try { ps.close(); } catch (SQLException ignored) { }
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
            if (v instanceof String && !((String) v).isBlank() && type != null) {
                try {
                    String s = ((String) v).trim();
                    if (type == Types.INTEGER || type == Types.SMALLINT || type == Types.TINYINT || type == Types.BIGINT || type == Types.NUMERIC || type == Types.DECIMAL) {
                        if (s.contains(".") || s.contains("e") || s.contains("E")) out.put(e.getKey(), Double.parseDouble(s));
                        else out.put(e.getKey(), Long.parseLong(s));
                    } else if (type == Types.FLOAT || type == Types.REAL || type == Types.DOUBLE) {
                        out.put(e.getKey(), Double.parseDouble(s));
                    } else if (type == Types.BOOLEAN) {
                        out.put(e.getKey(), s.equalsIgnoreCase("true") || s.equals("1") || s.equalsIgnoreCase("yes"));
                    } else {
                        out.put(e.getKey(), v);
                    }
                } catch (NumberFormatException ignored) { out.put(e.getKey(), v); }
            } else if (v instanceof String && ((String) v).isBlank()) {
                out.put(e.getKey(), null);
            } else {
                out.put(e.getKey(), v);
            }
        }
        return out;
    }

    private static void setParam(java.sql.PreparedStatement ps, int i, Object v) throws SQLException {
        if (v == null) ps.setNull(i, java.sql.Types.VARCHAR);
        else if (v instanceof Integer || v instanceof Long) ps.setLong(i, ((Number) v).longValue());
        else if (v instanceof Double || v instanceof Float) ps.setDouble(i, ((Number) v).doubleValue());
        else ps.setString(i, String.valueOf(v));
    }
}
