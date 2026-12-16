package ponto.tools.sql.adapter.out.jdbc;

import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Reads the schema tree (schemas → tables/views → columns), indexes, foreign keys,
 * and generates table DDL via DatabaseMetaData.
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
        List<String> names = new ArrayList<>();
        try (ResultSet rs = md.getSchemas()) {
            while (rs.next()) {
                String n = rs.getString("TABLE_SCHEM");
                if (n != null && !n.isBlank()) names.add(n);
            }
        }
        // MySQL returns databases as catalogs rather than schemas
        if (names.isEmpty()) {
            try (ResultSet rs = md.getCatalogs()) {
                while (rs.next()) {
                    String n = rs.getString("TABLE_CAT");
                    if (n != null && !n.isBlank()) names.add(n);
                }
            }
        }
        List<TreeNode> out = new ArrayList<>();
        for (String n : names) {
            TreeNode s = new TreeNode();
            s.kind = "schema";
            s.name = n;
            s.schema = n;
            out.add(s);
        }
        return out;
    }

    public List<TreeNode> tables(Connection conn, String schema) throws SQLException {
        DatabaseMetaData md = conn.getMetaData();
        List<TreeNode> out = new ArrayList<>();
        try (ResultSet rs = md.getTables(null, schema, "%", new String[]{"TABLE", "VIEW", "MATERIALIZED VIEW"})) {
            while (rs.next()) {
                TreeNode t = new TreeNode();
                String type = rs.getString("TABLE_TYPE");
                t.kind = type != null && type.toUpperCase().contains("VIEW") ? "view" : "table";
                t.name = rs.getString("TABLE_NAME");
                String s = rs.getString("TABLE_SCHEM");
                t.schema = (s == null || s.isBlank()) ? schema : s;
                t.type = type;
                out.add(t);
            }
        }
        // Fallback for MySQL where schema parameter maps to catalog
        if (out.isEmpty()) {
            try (ResultSet rs = md.getTables(schema, null, "%", new String[]{"TABLE", "VIEW"})) {
                while (rs.next()) {
                    TreeNode t = new TreeNode();
                    String type = rs.getString("TABLE_TYPE");
                    t.kind = type != null && type.toUpperCase().contains("VIEW") ? "view" : "table";
                    t.name = rs.getString("TABLE_NAME");
                    t.schema = schema;
                    t.type = type;
                    out.add(t);
                }
            }
        }
        return out;
    }

    /**
     * Autocomplete support: tables/views whose name contains {@code prefix}, across every
     * schema the connection can see. The pattern filter runs inside the driver so huge
     * catalogs are not fully walked; callers still re-filter in Java for exact matching.
     */
    public List<TreeNode> searchObjects(Connection conn, String prefix, int limit) throws SQLException {
        DatabaseMetaData md = conn.getMetaData();
        String pattern = "%" + (prefix == null ? "" : prefix.trim()) + "%";
        String[] types = new String[]{"TABLE", "VIEW", "MATERIALIZED VIEW"};
        List<TreeNode> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        try (ResultSet rs = md.getTables(null, null, pattern, types)) {
            collectTables(rs, out, seen, limit);
        }
        if (out.isEmpty()) {
            // MySQL maps schemas to catalogs; retry against the current catalog.
            String catalog = safeCatalog(conn);
            if (catalog != null && !catalog.isBlank()) {
                try (ResultSet rs = md.getTables(catalog, null, pattern, types)) {
                    collectTables(rs, out, seen, limit);
                }
            }
        }
        return out;
    }

    private static void collectTables(ResultSet rs, List<TreeNode> out, Set<String> seen, int limit)
            throws SQLException {
        while (rs.next() && out.size() < limit) {
            String name = rs.getString("TABLE_NAME");
            if (name == null || name.isBlank()) continue;
            String type = rs.getString("TABLE_TYPE");
            String s = rs.getString("TABLE_SCHEM");
            TreeNode t = new TreeNode();
            t.kind = type != null && type.toUpperCase().contains("VIEW") ? "view" : "table";
            t.name = name;
            t.schema = (s == null || s.isBlank()) ? "" : s;
            t.type = type;
            if (seen.add(t.schema + "." + t.name)) out.add(t);
        }
    }

    private static String safeCatalog(Connection conn) {
        try {
            return conn.getCatalog();
        } catch (SQLException ignored) {
            return null;
        }
    }

    public List<TreeNode> columns(Connection conn, String schema, String table) throws SQLException {
        List<Map<String, Object>> cols = columnsRaw(conn, schema, table);
        return cols.stream().map(c -> {
            TreeNode n = new TreeNode();
            n.kind = "column";
            n.name = (String) c.get("name");
            n.columns.add(c);
            return n;
        }).toList();
    }

    /** Rich column metadata list (used by table-data, schema tree, and table properties). */
    public List<Map<String, Object>> columnsRaw(Connection conn, String schema, String table) throws SQLException {
        DatabaseMetaData md = conn.getMetaData();
        List<Map<String, Object>> cols = new ArrayList<>();
        try (ResultSet rs = md.getColumns(null, schema, table, "%")) {
            readColumns(rs, cols);
        }
        if (cols.isEmpty()) {
            try (ResultSet rs = md.getColumns(schema, null, table, "%")) {
                readColumns(rs, cols);
            }
        }
        return cols;
    }

    private static void readColumns(ResultSet rs, List<Map<String, Object>> cols) throws SQLException {
        while (rs.next()) {
            Map<String, Object> c = new LinkedHashMap<>();
            c.put("name", rs.getString("COLUMN_NAME"));
            c.put("type", rs.getString("TYPE_NAME"));
            c.put("sqlType", rs.getInt("DATA_TYPE"));
            c.put("size", rs.getInt("COLUMN_SIZE"));
            c.put("scale", rs.getInt("DECIMAL_DIGITS"));
            c.put("nullable", rs.getInt("NULLABLE") == DatabaseMetaData.columnNullable);
            c.put("default", rs.getString("COLUMN_DEF"));
            c.put("position", rs.getInt("ORDINAL_POSITION"));
            try {
                String ai = rs.getString("IS_AUTOINCREMENT");
                c.put("autoIncrement", "YES".equalsIgnoreCase(ai));
            } catch (SQLException ignored) {
                c.put("autoIncrement", false);
            }
            try {
                String remarks = rs.getString("REMARKS");
                c.put("remarks", remarks == null ? "" : remarks);
            } catch (SQLException ignored) {
                c.put("remarks", "");
            }
            cols.add(c);
        }
    }

    /** Primary key column names in key sequence order. */
    public List<String> primaryKeys(Connection conn, String schema, String table) throws SQLException {
        DatabaseMetaData md = conn.getMetaData();
        List<String> pk = new ArrayList<>();
        try (ResultSet rs = md.getPrimaryKeys(null, schema, table)) {
            while (rs.next()) pk.add(rs.getString("COLUMN_NAME"));
        }
        if (pk.isEmpty()) {
            try (ResultSet rs = md.getPrimaryKeys(schema, null, table)) {
                while (rs.next()) pk.add(rs.getString("COLUMN_NAME"));
            }
        }
        return pk;
    }

    /** Indexes for a table grouped by index name. */
    public List<Map<String, Object>> indexes(Connection conn, String schema, String table) throws SQLException {
        DatabaseMetaData md = conn.getMetaData();
        Map<String, Map<String, Object>> byName = new LinkedHashMap<>();
        try (ResultSet rs = md.getIndexInfo(null, schema, table, false, true)) {
            collectIndexes(rs, byName);
        } catch (SQLException ignored) {
            // some drivers / views do not support getIndexInfo
        }
        return new ArrayList<>(byName.values());
    }

    @SuppressWarnings("unchecked")
    private static void collectIndexes(ResultSet rs, Map<String, Map<String, Object>> byName) throws SQLException {
        while (rs.next()) {
            String idxName = rs.getString("INDEX_NAME");
            String colName = rs.getString("COLUMN_NAME");
            if (idxName == null || colName == null) continue;
            Map<String, Object> idx = byName.computeIfAbsent(idxName, k -> {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("name", k);
                try {
                    m.put("unique", !rs.getBoolean("NON_UNIQUE"));
                } catch (SQLException e) {
                    m.put("unique", false);
                }
                m.put("columns", new ArrayList<String>());
                return m;
            });
            ((List<String>) idx.get("columns")).add(colName);
        }
    }

    /** Outgoing (imported) and incoming (exported) foreign keys for a table. */
    public Map<String, List<Map<String, Object>>> foreignKeys(Connection conn, String schema, String table) throws SQLException {
        DatabaseMetaData md = conn.getMetaData();
        List<Map<String, Object>> imported = new ArrayList<>();
        List<Map<String, Object>> exported = new ArrayList<>();
        try (ResultSet rs = md.getImportedKeys(null, schema, table)) {
            while (rs.next()) imported.add(fkRow(rs));
        } catch (SQLException ignored) { }
        try (ResultSet rs = md.getExportedKeys(null, schema, table)) {
            while (rs.next()) exported.add(fkRow(rs));
        } catch (SQLException ignored) { }
        Map<String, List<Map<String, Object>>> out = new LinkedHashMap<>();
        out.put("imported", imported);
        out.put("exported", exported);
        return out;
    }

    private static Map<String, Object> fkRow(ResultSet rs) throws SQLException {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("name", rs.getString("FK_NAME"));
        m.put("fkSchema", rs.getString("FKTABLE_SCHEM"));
        m.put("fkTable", rs.getString("FKTABLE_NAME"));
        m.put("fkColumn", rs.getString("FKCOLUMN_NAME"));
        m.put("pkSchema", rs.getString("PKTABLE_SCHEM"));
        m.put("pkTable", rs.getString("PKTABLE_NAME"));
        m.put("pkColumn", rs.getString("PKCOLUMN_NAME"));
        return m;
    }

    /** Full table metadata bundle (columns, PKs, FKs, indexes, generated DDL). */
    public Map<String, Object> tableDetails(Connection conn, String dbType, String schema, String table) throws SQLException {
        List<Map<String, Object>> cols = columnsRaw(conn, schema, table);
        List<String> pks = primaryKeys(conn, schema, table);
        Set<String> pkSet = Set.copyOf(pks);
        Map<String, List<Map<String, Object>>> fks = foreignKeys(conn, schema, table);
        List<Map<String, Object>> idxs = indexes(conn, schema, table);

        Set<String> fkCols = fks.get("imported").stream()
                .map(f -> String.valueOf(f.get("fkColumn")))
                .collect(java.util.stream.Collectors.toSet());
        for (Map<String, Object> c : cols) {
            String n = String.valueOf(c.get("name"));
            c.put("primaryKey", pkSet.contains(n));
            c.put("foreignKey", fkCols.contains(n));
        }

        String ddl = generateDdl(dbType, schema, table, cols, pks, fks.get("imported"), idxs);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("schema", schema);
        out.put("table", table);
        out.put("columns", cols);
        out.put("primaryKeys", pks);
        out.put("importedKeys", fks.get("imported"));
        out.put("exportedKeys", fks.get("exported"));
        out.put("indexes", idxs);
        out.put("ddl", ddl);
        return out;
    }

    @SuppressWarnings("unchecked")
    static String generateDdl(String dbType, String schema, String table,
                              List<Map<String, Object>> cols, List<String> pks,
                              List<Map<String, Object>> importedFks, List<Map<String, Object>> indexes) {
        StringBuilder sb = new StringBuilder();
        sb.append("CREATE TABLE ").append(EditService.schemaPrefix(dbType, schema, table)).append(" (\n");
        List<String> defs = new ArrayList<>();
        for (Map<String, Object> c : cols) {
            String name = String.valueOf(c.get("name"));
            String type = String.valueOf(c.get("type"));
            int size = c.get("size") instanceof Number n ? n.intValue() : 0;
            int scale = c.get("scale") instanceof Number n ? n.intValue() : 0;
            boolean nullable = Boolean.TRUE.equals(c.get("nullable"));
            Object def = c.get("default");

            StringBuilder line = new StringBuilder("  ");
            line.append(EditService.quoteIdent(dbType, name)).append(" ").append(type);
            String ut = type.toUpperCase();
            if ((ut.contains("CHAR") || ut.contains("VAR")) && size > 0 && size < 100000 && !type.contains("(")) {
                line.append("(").append(size).append(")");
            } else if ((ut.equals("NUMERIC") || ut.equals("DECIMAL") || ut.equals("NUMBER")) && size > 0 && !type.contains("(")) {
                line.append("(").append(size);
                if (scale > 0) line.append(", ").append(scale);
                line.append(")");
            }
            if (!nullable) line.append(" NOT NULL");
            if (def != null && !String.valueOf(def).isBlank()) {
                line.append(" DEFAULT ").append(def);
            }
            defs.add(line.toString());
        }
        if (pks != null && !pks.isEmpty()) {
            defs.add("  PRIMARY KEY (" + String.join(", ", pks.stream().map(p -> EditService.quoteIdent(dbType, p)).toList()) + ")");
        }
        if (importedFks != null) {
            for (Map<String, Object> fk : importedFks) {
                String fkName = String.valueOf(fk.getOrDefault("name", "fk"));
                String fkCol = String.valueOf(fk.get("fkColumn"));
                String pkSchema = fk.get("pkSchema") == null ? schema : String.valueOf(fk.get("pkSchema"));
                String pkTable = String.valueOf(fk.get("pkTable"));
                String pkCol = String.valueOf(fk.get("pkColumn"));
                defs.add("  CONSTRAINT " + EditService.quoteIdent(dbType, fkName)
                        + " FOREIGN KEY (" + EditService.quoteIdent(dbType, fkCol) + ")"
                        + " REFERENCES " + EditService.schemaPrefix(dbType, pkSchema, pkTable)
                        + " (" + EditService.quoteIdent(dbType, pkCol) + ")");
            }
        }
        sb.append(String.join(",\n", defs)).append("\n);\n");

        if (indexes != null) {
            for (Map<String, Object> idx : indexes) {
                String idxName = String.valueOf(idx.get("name"));
                boolean unique = Boolean.TRUE.equals(idx.get("unique"));
                List<String> idxCols = (List<String>) idx.get("columns");
                if (idxCols == null || idxCols.isEmpty()) continue;
                sb.append("\nCREATE ").append(unique ? "UNIQUE " : "").append("INDEX ")
                        .append(EditService.quoteIdent(dbType, idxName))
                        .append(" ON ").append(EditService.schemaPrefix(dbType, schema, table))
                        .append(" (").append(String.join(", ", idxCols.stream().map(c -> EditService.quoteIdent(dbType, c)).toList())).append(");");
            }
        }
        return sb.toString();
    }
}
