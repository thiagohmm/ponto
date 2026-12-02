package ponto.sql;

import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Runs SQL and packages the result. SELECT queries produce columns + rows
 * (bounded to a page size); everything else reports an update count.
 */
public final class JdbcExecutor {

    public static final int DEFAULT_MAX_ROWS = 500;
    public static final int HARD_MAX_ROWS = 5000;

    /** Executes the SQL string on the connection. */
    public Map<String, Object> execute(Connection conn, String sql, String requestedDriverType)
            throws SQLException {
        return execute(conn, sql, requestedDriverType, 0);
    }

    /** Executes the SQL string on the connection with an optional statement query timeout (seconds). */
    public Map<String, Object> execute(Connection conn, String sql, String requestedDriverType, int queryTimeoutSec)
            throws SQLException {
        if (sql == null || sql.isBlank()) {
            throw new IllegalArgumentException("SQL vazio.");
        }
        String trimmed = sql.trim();
        long start = System.currentTimeMillis();
        List<Map<String, Object>> results = new ArrayList<>();

        // Split a multi-statement script only when it is a script (more than one ;)
        boolean multi = trimmed.contains(";") && !isSingleStatement(trimmed);
        if (!multi) {
            results.add(runOne(conn, trimmed, queryTimeoutSec));
        } else {
            for (String stmt : splitStatements(trimmed)) {
                if (stmt.isBlank()) continue;
                results.add(runOne(conn, stmt, queryTimeoutSec));
            }
        }
        long elapsed = System.currentTimeMillis() - start;
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("elapsedMs", elapsed);
        out.put("results", results);
        return out;
    }

    private Map<String, Object> runOne(Connection conn, String stmt, int queryTimeoutSec) throws SQLException {
        var st = conn.createStatement();
        st.setMaxRows(HARD_MAX_ROWS);
        if (queryTimeoutSec > 0) st.setQueryTimeout(queryTimeoutSec);
        try {
            boolean hadResult = st.execute(stmt);
            Map<String, Object> one = new LinkedHashMap<>();
            one.put("sql", stmt);
            if (hadResult) {
                Map<String, Object> res = resultSetToMap(st.getResultSet());
                one.put("type", "select");
                one.putAll(res);
                st.getMoreResults();
                while (st.getMoreResults()) {
                    Map<String, Object> more = resultSetToMap(st.getResultSet());
                    if (more.get("columns") != null || more.get("rows") != null) {
                        one.put("extra", more);
                    }
                }
            } else {
                one.put("type", "update");
                one.put("updateCount", st.getUpdateCount());
                while (st.getMoreResults()) {
                    Map<String, Object> more = resultSetToMap(st.getResultSet());
                    one.put("extra", more);
                }
            }
            return one;
        } finally {
            try { st.close(); } catch (SQLException ignored) { }
        }
    }

    private static boolean isSingleStatement(String s) {
        // crude: a single trailing semicolon means one statement
        String t = s.endsWith(";") ? s.substring(0, s.length() - 1) : s;
        return !t.contains(";");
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
        ResultSetMetaData md = rs.getMetaData();
        int cols = md.getColumnCount();
        List<String> columnNames = new ArrayList<>();
        List<String> labels = new ArrayList<>();
        for (int i = 1; i <= cols; i++) {
            columnNames.add(md.getColumnName(i));
            labels.add(md.getColumnLabel(i));
        }
        List<Map<String, Object>> rows = new ArrayList<>();
        while (rs.next()) {
            Map<String, Object> row = new LinkedHashMap<>();
            for (int i = 1; i <= cols; i++) {
                row.put(labels.get(i - 1), plainValue(rs, i));
            }
            rows.add(row);
        }
        List<Integer> types = new ArrayList<>();
        for (int i = 1; i <= cols; i++) types.add(md.getColumnType(i));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("columns", columnNames);
        out.put("labels", labels);
        out.put("types", types);
        out.put("rows", rows);
        out.put("rowCount", rows.size());
        out.put("truncated", rows.size() >= HARD_MAX_ROWS);
        return out;
    }

    /** Plain values for JSON: dates/timestamps as ISO strings, everything else as-is. */
    static Object plainValue(ResultSet rs, int index) throws SQLException {
        Object v = rs.getObject(index);
        if (v instanceof java.sql.Date d) {
            return d.toString();
        }
        if (v instanceof java.sql.Timestamp t) {
            return t.toString().replace(' ', 'T');
        }
        if (v instanceof java.util.Date d) {
            return d.toString();
        }
        return v;
    }
}
