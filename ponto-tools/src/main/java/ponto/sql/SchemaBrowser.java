package ponto.sql;

import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Reads the schema tree (schemas → tables/views → columns) via DatabaseMetaData.
 */
public final class SchemaBrowser {

    public static final class TreeNode {
        public String kind;      // schema | table | view | column
        public String name;
        public String schema;
        public String type;      // e.g. BASE TABLE, VIEW
        public List<Map<String, Object>> columns = new ArrayList<>();
        public List<TreeNode> children = new ArrayList<>();

        Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("kind", kind);
            m.put("name", name);
            m.put("schema", schema);
            if (type != null) m.put("type", type);
            if (!columns.isEmpty()) m.put("columns", columns);
            if (!children.isEmpty()) {
                List<Map<String, Object>> ch = new ArrayList<>();
                for (TreeNode t : children) ch.add(t.toMap());
                m.put("children", ch);
            }
            return m;
        }
    }

    public List<TreeNode> schemas(Connection conn) throws SQLException {
        DatabaseMetaData md = conn.getMetaData();
        String schemaPattern = "%";
        try (ResultSet rs = md.getSchemas()) {
            List<String> names = new ArrayList<>();
            while (rs.next()) names.add(rs.getString("TABLE_SCHEM"));
            List<TreeNode> out = new ArrayList<>();
            for (String n : names) {
                if (n == null) continue;
                TreeNode s = new TreeNode();
                s.kind = "schema";
                s.name = n;
                s.schema = n;
                out.add(s);
            }
            return out;
        }
    }

    public List<TreeNode> tables(Connection conn, String schema) throws SQLException {
        DatabaseMetaData md = conn.getMetaData();
        List<TreeNode> out = new ArrayList<>();
        try (ResultSet rs = md.getTables(null, schema, "%", new String[]{"TABLE", "VIEW"})) {
            while (rs.next()) {
                TreeNode t = new TreeNode();
                String type = rs.getString("TABLE_TYPE");
                t.kind = "VIEW".equalsIgnoreCase(type) ? "view" : "table";
                t.name = rs.getString("TABLE_NAME");
                t.schema = rs.getString("TABLE_SCHEM");
                t.type = type;
                out.add(t);
            }
        }
        return out;
    }

    public List<TreeNode> columns(Connection conn, String schema, String table) throws SQLException {
        DatabaseMetaData md = conn.getMetaData();
        List<Map<String, Object>> cols = new ArrayList<>();
        try (ResultSet rs = md.getColumns(null, schema, table, "%")) {
            while (rs.next()) {
                Map<String, Object> c = new LinkedHashMap<>();
                c.put("name", rs.getString("COLUMN_NAME"));
                c.put("type", rs.getString("TYPE_NAME"));
                c.put("sqlType", rs.getInt("DATA_TYPE"));
                c.put("nullable", rs.getInt("NULLABLE") == DatabaseMetaData.columnNullable);
                c.put("default", rs.getString("COLUMN_DEF"));
                c.put("position", rs.getInt("ORDINAL_POSITION"));
                cols.add(c);
            }
        }
        return cols.stream().map(c -> {
            TreeNode n = new TreeNode();
            n.kind = "column";
            n.name = (String) c.get("name");
            n.columns.add(c);
            return n;
        }).toList();
    }

    /** Column list as plain maps (for the table-data endpoint). */
    public List<Map<String, Object>> columnsRaw(Connection conn, String schema, String table) throws SQLException {
        DatabaseMetaData md = conn.getMetaData();
        List<Map<String, Object>> cols = new ArrayList<>();
        try (ResultSet rs = md.getColumns(null, schema, table, "%")) {
            while (rs.next()) {
                Map<String, Object> c = new LinkedHashMap<>();
                c.put("name", rs.getString("COLUMN_NAME"));
                c.put("type", rs.getString("TYPE_NAME"));
                c.put("sqlType", rs.getInt("DATA_TYPE"));
                c.put("nullable", rs.getInt("NULLABLE") == DatabaseMetaData.columnNullable);
                c.put("default", rs.getString("COLUMN_DEF"));
                c.put("position", rs.getInt("ORDINAL_POSITION"));
                cols.add(c);
            }
        }
        return cols;
    }

    /**
     * Primary keys for a table: column name → position, plus which column is
     * marked as primary key. Used to key inline edits and deletes.
     */
    public List<String> primaryKeys(Connection conn, String schema, String table) throws SQLException {
        DatabaseMetaData md = conn.getMetaData();
        List<String> pk = new ArrayList<>();
        try (ResultSet rs = md.getPrimaryKeys(null, schema, table)) {
            while (rs.next()) {
                pk.add(rs.getString("COLUMN_NAME"));
            }
        }
        return pk;
    }
}
