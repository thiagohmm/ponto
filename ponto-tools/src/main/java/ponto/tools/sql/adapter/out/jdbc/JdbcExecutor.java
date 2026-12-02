package ponto.tools.sql.adapter.out.jdbc;

import java.sql.Array;
import java.sql.Blob;
import java.sql.Clob;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Runs SQL and packages the result. SELECT queries produce columns + types + rows
 * (bounded to a configurable page size); everything else reports an update count.
 */
public final class JdbcExecutor {

    public static final int DEFAULT_MAX_ROWS = 500;
    public static final int HARD_MAX_ROWS = 5000;

    /** Executes the SQL string on the connection. */
    public Map<String, Object> execute(Connection conn, String sql, String requestedDriverType)
            throws SQLException {
        return execute(conn, sql, requestedDriverType, 0, DEFAULT_MAX_ROWS);
    }

    /** Executes the SQL string on the connection with an optional statement query timeout (seconds). */
    public Map<String, Object> execute(Connection conn, String sql, String requestedDriverType, int queryTimeoutSec)
            throws SQLException {
        return execute(conn, sql, requestedDriverType, queryTimeoutSec, DEFAULT_MAX_ROWS);
    }

    /** Executes the SQL string on the connection with optional timeout and maxRows cap. */
    public Map<String, Object> execute(Connection conn, String sql, String requestedDriverType,
                                       int queryTimeoutSec, int maxRows) throws SQLException {
        if (sql == null || sql.isBlank()) {
            throw new IllegalArgumentException("SQL vazio.");
        }
        int cap = maxRows <= 0 ? DEFAULT_MAX_ROWS : Math.min(maxRows, HARD_MAX_ROWS);
        String trimmed = sql.trim();
        long start = System.currentTimeMillis();
        List<Map<String, Object>> results = new ArrayList<>();

        List<String> statements = splitStatements(trimmed);
        if (statements.isEmpty()) {
            throw new IllegalArgumentException("SQL vazio.");
        }
        for (String stmt : statements) {
            if (stmt.isBlank()) continue;
            results.add(runOne(conn, stmt, queryTimeoutSec, cap));
        }
        long elapsed = System.currentTimeMillis() - start;
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("elapsedMs", elapsed);
        out.put("results", results);
        return out;
    }

    /** Runs a dialect-appropriate EXPLAIN plan for the given SQL statement. */
    public Map<String, Object> explain(Connection conn, String dbType, String sql, int queryTimeoutSec)
            throws SQLException {
        if (sql == null || sql.isBlank()) {
            throw new IllegalArgumentException("SQL vazio.");
        }
        String clean = sql.trim();
        if (clean.endsWith(";")) clean = clean.substring(0, clean.length() - 1).trim();
        String type = dbType == null ? "" : dbType.toUpperCase();
        long start = System.currentTimeMillis();

        if ("SQLSERVER".equals(type)) {
            try (Statement st = conn.createStatement()) {
                if (queryTimeoutSec > 0) st.setQueryTimeout(queryTimeoutSec);
                st.execute("SET SHOWPLAN_TEXT ON");
                try {
                    boolean hasRs = st.execute(clean);
                    Map<String, Object> res = hasRs
                            ? resultSetToMap(st.getResultSet(), HARD_MAX_ROWS)
                            : Map.of("columns", List.of("plan"), "labels", List.of("plan"), "rows", List.of(), "rowCount", 0);
                    Map<String, Object> out = new LinkedHashMap<>();
                    out.put("elapsedMs", System.currentTimeMillis() - start);
                    out.put("sql", clean);
                    out.putAll(res);
                    return out;
                } finally {
                    try { st.execute("SET SHOWPLAN_TEXT OFF"); } catch (SQLException ignored) { }
                }
            }
        }

        if ("ORACLE".equals(type)) {
            try (Statement st = conn.createStatement()) {
                if (queryTimeoutSec > 0) st.setQueryTimeout(queryTimeoutSec);
                st.execute("EXPLAIN PLAN FOR " + clean);
                try (ResultSet rs = st.executeQuery("SELECT * FROM TABLE(DBMS_XPLAN.DISPLAY())")) {
                    Map<String, Object> res = resultSetToMap(rs, HARD_MAX_ROWS);
                    Map<String, Object> out = new LinkedHashMap<>();
                    out.put("elapsedMs", System.currentTimeMillis() - start);
                    out.put("sql", "EXPLAIN PLAN FOR " + clean);
                    out.putAll(res);
                    return out;
                }
            }
        }

        // PostgreSQL & MySQL
        String explainSql = "EXPLAIN " + clean;
        try (Statement st = conn.createStatement()) {
            if (queryTimeoutSec > 0) st.setQueryTimeout(queryTimeoutSec);
            try (ResultSet rs = st.executeQuery(explainSql)) {
                Map<String, Object> res = resultSetToMap(rs, HARD_MAX_ROWS);
                Map<String, Object> out = new LinkedHashMap<>();
                out.put("elapsedMs", System.currentTimeMillis() - start);
                out.put("sql", explainSql);
                out.putAll(res);
                return out;
            }
        }
    }

    private Map<String, Object> runOne(Connection conn, String stmt, int queryTimeoutSec, int maxRows) throws SQLException {
        Statement st = conn.createStatement();
        st.setMaxRows(maxRows);
        if (queryTimeoutSec > 0) st.setQueryTimeout(queryTimeoutSec);
        try {
            boolean hadResult = st.execute(stmt);
            Map<String, Object> one = new LinkedHashMap<>();
            one.put("sql", stmt);
            if (hadResult) {
                Map<String, Object> res = resultSetToMap(st.getResultSet(), maxRows);
                one.put("type", "select");
                one.putAll(res);
                while (st.getMoreResults()) {
                    Map<String, Object> more = resultSetToMap(st.getResultSet(), maxRows);
                    if (more.get("columns") != null || more.get("rows") != null) {
                        one.put("extra", more);
                    }
                }
            } else {
                one.put("type", "update");
                one.put("updateCount", st.getUpdateCount());
                while (st.getMoreResults()) {
                    Map<String, Object> more = resultSetToMap(st.getResultSet(), maxRows);
                    one.put("extra", more);
                }
            }
            return one;
        } finally {
            try { st.close(); } catch (SQLException ignored) { }
        }
    }

    /** Splits on ; outside of quotes/comments (best effort). */
    static List<String> splitStatements(String sql) {
        List<String> out = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        boolean inSingle = false, inDouble = false, inBacktick = false;
        int i = 0;
        while (i < sql.length()) {
            char c = sql.charAt(i);
            char next = i + 1 < sql.length() ? sql.charAt(i + 1) : '\0';
            if (inSingle) {
                cur.append(c);
                if (c == '\'' && next == '\'') { cur.append(next); i += 2; continue; }
                if (c == '\'') inSingle = false;
                i++;
                continue;
            }
            if (inDouble) {
                cur.append(c);
                if (c == '"' && next == '"') { cur.append(next); i += 2; continue; }
                if (c == '"') inDouble = false;
                i++;
                continue;
            }
            if (inBacktick) {
                cur.append(c);
                if (c == '`' && next == '`') { cur.append(next); i += 2; continue; }
                if (c == '`') inBacktick = false;
                i++;
                continue;
            }
            if (c == '\'') { inSingle = true; cur.append(c); i++; continue; }
            if (c == '"') { inDouble = true; cur.append(c); i++; continue; }
            if (c == '`') { inBacktick = true; cur.append(c); i++; continue; }
            if (c == '-' && next == '-') { // line comment
                while (i < sql.length() && sql.charAt(i) != '\n' && sql.charAt(i) != '\r') {
                    cur.append(sql.charAt(i)); i++;
                }
                continue;
            }
            if (c == '/' && next == '*') { // block comment
                int end = sql.indexOf("*/", i + 2);
                if (end < 0) { cur.append(sql.substring(i)); break; }
                cur.append(sql, i, end + 2); i = end + 2; continue;
            }
            if (c == ';') {
                String s = cur.toString().trim();
                if (!s.isEmpty()) out.add(s);
                cur = new StringBuilder();
                i++;
                continue;
            }
            cur.append(c);
            i++;
        }
        String tail = cur.toString().trim();
        if (!tail.isEmpty()) out.add(tail);
        return out;
    }

    Map<String, Object> resultSetToMap(ResultSet rs) throws SQLException {
        return resultSetToMap(rs, HARD_MAX_ROWS);
    }

    Map<String, Object> resultSetToMap(ResultSet rs, int maxRows) throws SQLException {
        ResultSetMetaData md = rs.getMetaData();
        int cols = md.getColumnCount();
        List<String> columnNames = new ArrayList<>();
        List<String> labels = new ArrayList<>();
        List<Integer> types = new ArrayList<>();
        List<String> typeNames = new ArrayList<>();
        Map<String, Integer> seenLabels = new LinkedHashMap<>();

        for (int i = 1; i <= cols; i++) {
            columnNames.add(md.getColumnName(i));
            String rawLabel = md.getColumnLabel(i);
            if (rawLabel == null || rawLabel.isBlank()) rawLabel = "col_" + i;
            int count = seenLabels.getOrDefault(rawLabel, 0);
            seenLabels.put(rawLabel, count + 1);
            labels.add(count == 0 ? rawLabel : rawLabel + "_" + (count + 1));
            types.add(md.getColumnType(i));
            String tn = md.getColumnTypeName(i);
            typeNames.add(tn == null ? "" : tn);
        }
        List<Map<String, Object>> rows = new ArrayList<>();
        while (rs.next()) {
            Map<String, Object> row = new LinkedHashMap<>();
            for (int i = 1; i <= cols; i++) {
                row.put(labels.get(i - 1), plainValue(rs, i));
            }
            rows.add(row);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("columns", columnNames);
        out.put("labels", labels);
        out.put("types", types);
        out.put("typeNames", typeNames);
        out.put("rows", rows);
        out.put("rowCount", rows.size());
        out.put("truncated", rows.size() >= maxRows);
        return out;
    }

    /** Plain JSON-friendly values: dates/timestamps as ISO, CLOB as text, BLOB/bytes as base64 preview, arrays as string. */
    static Object plainValue(ResultSet rs, int index) throws SQLException {
        Object v = rs.getObject(index);
        if (v == null) return null;
        if (v instanceof java.sql.Date d) {
            return d.toString();
        }
        if (v instanceof java.sql.Timestamp t) {
            return t.toString().replace(' ', 'T');
        }
        if (v instanceof java.sql.Time t) {
            return t.toString();
        }
        if (v instanceof java.util.Date d) {
            return d.toString();
        }
        if (v instanceof Clob clob) {
            long len = Math.min(clob.length(), 1_000_000L);
            return len == 0 ? "" : clob.getSubString(1, (int) len);
        }
        if (v instanceof Blob blob) {
            long len = blob.length();
            int readLen = (int) Math.min(len, 65536L);
            byte[] bytes = readLen == 0 ? new byte[0] : blob.getBytes(1, readLen);
            return "base64:" + Base64.getEncoder().encodeToString(bytes);
        }
        if (v instanceof byte[] bytes) {
            int readLen = Math.min(bytes.length, 65536);
            byte[] slice = readLen == bytes.length ? bytes : Arrays.copyOf(bytes, readLen);
            return "base64:" + Base64.getEncoder().encodeToString(slice);
        }
        if (v instanceof Array arr) {
            try {
                Object inner = arr.getArray();
                if (inner instanceof Object[] oa) return Arrays.deepToString(oa);
                return String.valueOf(inner);
            } catch (SQLException e) {
                return arr.toString();
            }
        }
        if (v instanceof Number || v instanceof Boolean || v instanceof String) {
            return v;
        }
        // UUID, PGobject (json/jsonb/inet/etc.), BigDecimal, OffsetDateTime, etc.
        return v.toString();
    }
}
