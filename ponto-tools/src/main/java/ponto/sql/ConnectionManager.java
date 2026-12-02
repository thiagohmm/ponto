package ponto.sql;

import java.sql.Connection;
import java.sql.DriverManager;
import java.util.Map;

/**
 * Holds a single connection definition and hands out JDBC connections.
 * There is no pooling yet: connections are short-lived and closed when the
 * caller is done. This keeps behavior simple and predictable for a local tool.
 */
public final class ConnectionManager {

    private final SqlStore store;

    public ConnectionManager(SqlStore store) {
        this.store = store;
    }

    /** Builds the JDBC URL for a stored connection. */
    public static String jdbcUrl(Map<String, Object> c) {
        String type = String.valueOf(c.getOrDefault("type", "")).toUpperCase();
        String host = String.valueOf(c.get("host"));
        int port = c.get("port") instanceof Number n ? n.intValue() : 0;
        String database = String.valueOf(c.getOrDefault("database", ""));
        return switch (type) {
            case "POSTGRESQL" ->
                "jdbc:postgresql://" + host + ":" + port + "/" + database;
            case "MYSQL" ->
                "jdbc:mysql://" + host + ":" + port + "/" + database
                        + "?useUnicode=true&characterEncoding=UTF-8&useSSL=false";
            case "SQLSERVER" ->
                "jdbc:sqlserver://" + host + ":" + port + ";databaseName=" + database;
            case "ORACLE" ->
                // Database name may be a service name or SID; use the SID form.
                "jdbc:oracle:thin:@//" + host + ":" + port + "/" + database;
            default -> throw new IllegalArgumentException("Tipo de banco não suportado: " + type);
        };
    }

    public static String driverClass(String type) {
        return switch (type.toUpperCase()) {
            case "POSTGRESQL" -> "org.postgresql.Driver";
            case "MYSQL" -> "com.mysql.cj.jdbc.Driver";
            case "SQLSERVER" -> "com.microsoft.sqlserver.jdbc.SQLServerDriver";
            case "ORACLE" -> "oracle.jdbc.OracleDriver";
            default -> throw new IllegalArgumentException("Tipo de banco não suportado: " + type);
        };
    }

    /** Opens a fresh connection. Caller must close it. */
    public Connection open(String connectionId) throws Exception {
        Map<String, Object> c = store.get(connectionId);
        if (c == null) throw new IllegalArgumentException("Conexão não encontrada: " + connectionId);
        String type = String.valueOf(c.get("type"));
        try {
            Class.forName(driverClass(type));
        } catch (ClassNotFoundException e) {
            throw new IllegalStateException("Driver JDBC não disponível para " + type + ".", e);
        }
        Connection conn = DriverManager.getConnection(jdbcUrl(c),
                String.valueOf(c.get("user")), store.getPassword(connectionId));
        // Never leak an uncommitted transaction across requests.
        conn.setAutoCommit(true);
        return conn;
    }

    /**
     * Opens a connection and runs the operation in a try-with-resources block.
     * Errors thrown by the operation propagate as-is.
     */
    public <T> T withConnection(String connectionId, SqlOperation<T> op) throws Exception {
        try (Connection conn = open(connectionId)) {
            return op.run(conn);
        }
    }

    @FunctionalInterface
    public interface SqlOperation<T> {
        T run(Connection conn) throws Exception;
    }
}
