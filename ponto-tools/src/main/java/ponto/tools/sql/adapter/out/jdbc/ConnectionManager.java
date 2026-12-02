package ponto.tools.sql.adapter.out.jdbc;

import ponto.tools.sql.adapter.out.ssh.SshTunnel;
import ponto.tools.sql.adapter.out.storage.SqlStore;

import java.sql.Connection;
import java.sql.DriverManager;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Properties;

/**
 * Builds JDBC URLs and driver properties for Oracle, PostgreSQL, MySQL and
 * SQL Server (CloudBeaver-parity modes: Host/URL, Oracle Service/SID/TNS/Role,
 * Auth models, SSL/TLS, SSH Tunnel and custom Driver Properties).
 */
public final class ConnectionManager {

    public record Secrets(
            String password,
            String sslKeyPassword,
            String sslTrustPassword,
            String sshPassword,
            String sshPrivateKey,
            String sshPassphrase) {
        public static Secrets empty() {
            return new Secrets("", "", "", "", "", "");
        }
    }

    private final SqlStore store;

    public ConnectionManager(SqlStore store) {
        this.store = store;
    }

    /** Builds the JDBC URL for a stored connection (no secrets embedded). */
    public static String jdbcUrl(Map<String, Object> c) {
        return jdbcUrl(c, null, 0);
    }

    /** Builds the JDBC URL, optionally redirecting host/port through an SSH tunnel. */
    public static String jdbcUrl(Map<String, Object> c, String hostOverride, int portOverride) {
        String type = str(c.get("type")).toUpperCase();
        String mode = str(c.get("connectionMode")).toUpperCase();
        String oracleConnectBy = str(c.get("oracleConnectBy")).toUpperCase();
        if ("ORACLE".equals(type) && "CUSTOM".equals(oracleConnectBy)) mode = "URL";

        if ("URL".equals(mode)) {
            String custom = str(c.get("jdbcUrl"));
            if (custom.isEmpty()) throw new IllegalArgumentException("URL JDBC obrigatória no modo URL.");
            return custom;
        }

        String host = (hostOverride != null && !hostOverride.isBlank()) ? hostOverride : str(c.get("host"));
        int port = portOverride > 0 ? portOverride : intVal(c.get("port"), 0);
        String database = str(c.get("database"));
        boolean ssl = boolVal(c.get("ssl"), false);
        int connectTimeout = intVal(c.get("connectTimeout"), 0);

        switch (type) {
            case "POSTGRESQL" -> {
                StringBuilder url = new StringBuilder("jdbc:postgresql://").append(host).append(":").append(port)
                        .append("/").append(database);
                List<String> q = new ArrayList<>();
                if (ssl) {
                    q.add("sslmode=" + pgSslMode(c));
                    addParam(q, "sslrootcert", str(c.get("sslCaCert")));
                    addParam(q, "sslcert", str(c.get("sslClientCert")));
                    addParam(q, "sslkey", str(c.get("sslClientKey")));
                    addParam(q, "sslfactory", str(c.get("sslFactory")));
                } else {
                    String explicitMode = str(c.get("sslMode")).toLowerCase();
                    if ("disable".equals(explicitMode) || "allow".equals(explicitMode) || "prefer".equals(explicitMode)) {
                        q.add("sslmode=" + explicitMode);
                    }
                }
                addParam(q, "currentSchema", str(c.get("currentSchema")));
                addParam(q, "ApplicationName", str(c.get("applicationName")));
                if (connectTimeout > 0) q.add("connectTimeout=" + connectTimeout);
                if (!q.isEmpty()) url.append("?").append(String.join("&", q));
                return url.toString();
            }
            case "MYSQL" -> {
                StringBuilder url = new StringBuilder("jdbc:mysql://").append(host).append(":").append(port);
                if (!database.isEmpty()) url.append("/").append(database);
                List<String> q = new ArrayList<>();
                q.add("useUnicode=true");
                q.add("characterEncoding=UTF-8");
                if (ssl) {
                    q.add("sslMode=" + mysqlSslMode(c));
                    addParam(q, "sslRootCA", str(c.get("sslCaCert")));
                    addParam(q, "sslCert", str(c.get("sslClientCert")));
                    addParam(q, "sslKey", str(c.get("sslClientKey")));
                    addParam(q, "enabledTLSProtocols", str(c.get("enabledTlsProtocols")));
                } else {
                    q.add("useSSL=false");
                }
                if (boolVal(c.get("allowPublicKeyRetrieval"), false)) {
                    q.add("allowPublicKeyRetrieval=true");
                }
                addParam(q, "serverTimezone", str(c.get("serverTimezone")));
                addParam(q, "zeroDateTimeBehavior", str(c.get("zeroDateTimeBehavior")));
                if (connectTimeout > 0) q.add("connectTimeout=" + (connectTimeout * 1000));
                url.append("?").append(String.join("&", q));
                return url.toString();
            }
            case "SQLSERVER" -> {
                String instanceName = str(c.get("instanceName"));
                StringBuilder url = new StringBuilder("jdbc:sqlserver://").append(host);
                if (!instanceName.isEmpty() && port <= 0) {
                    url.append("\\").append(instanceName);
                } else if (port > 0) {
                    url.append(":").append(port);
                }
                if (!instanceName.isEmpty() && port > 0) {
                    url.append(";instanceName=").append(instanceName);
                }
                if (!database.isEmpty()) url.append(";databaseName=").append(database);

                String encrypt = str(c.get("encrypt")).toLowerCase();
                if (encrypt.isEmpty()) encrypt = ssl ? "true" : "";
                if (!encrypt.isEmpty()) {
                    url.append(";encrypt=").append(encrypt);
                }
                if (ssl || "true".equals(encrypt) || "strict".equals(encrypt)) {
                    boolean trust = boolVal(c.get("sslTrustServer"), false);
                    url.append(";trustServerCertificate=").append(trust);
                    String hostInCert = str(c.get("hostNameInCertificate"));
                    if (!hostInCert.isEmpty()) url.append(";hostNameInCertificate=").append(hostInCert);
                    String ca = str(c.get("sslCaCert"));
                    if (!ca.isEmpty()) url.append(";serverCertificate=").append(urlEncode(ca));
                    String clientCert = str(c.get("sslClientCert"));
                    if (!clientCert.isEmpty()) url.append(";sslKeystore=").append(urlEncode(clientCert));
                    String trustStore = str(c.get("sslTrustStore"));
                    if (!trustStore.isEmpty()) url.append(";trustStore=").append(trustStore);
                }
                if (boolVal(c.get("multiSubnetFailover"), false)) {
                    url.append(";multiSubnetFailover=true");
                }
                String appIntent = str(c.get("applicationIntent"));
                if (!appIntent.isEmpty()) url.append(";applicationIntent=").append(appIntent);
                if (connectTimeout > 0) url.append(";loginTimeout=").append(connectTimeout);
                return url.toString();
            }
            case "ORACLE" -> {
                if ("TNS".equals(oracleConnectBy)) {
                    return "jdbc:oracle:thin:@" + database;
                }
                boolean tcps = ssl || "TCPS".equalsIgnoreCase(str(c.get("sslProtocol")));
                if ("SID".equals(oracleConnectBy)) {
                    if (tcps) {
                        return "jdbc:oracle:thin:@(DESCRIPTION=(ADDRESS=(PROTOCOL=TCPS)(HOST="
                                + host + ")(PORT=" + port + "))(CONNECT_DATA=(SID=" + database + ")))";
                    }
                    return "jdbc:oracle:thin:@" + host + ":" + port + ":" + database;
                }
                // Default: SERVICE Name
                if (tcps) {
                    return "jdbc:oracle:thin:@(DESCRIPTION=(ADDRESS=(PROTOCOL=TCPS)(HOST="
                            + host + ")(PORT=" + port + "))(CONNECT_DATA=(SERVICE_NAME=" + database + ")))";
                }
                return "jdbc:oracle:thin:@//" + host + ":" + port + "/" + database;
            }
            default -> throw new IllegalArgumentException("Tipo de banco não suportado: " + type);
        }
    }

    /** Builds JDBC driver properties (credentials, auth models, SSL passwords, custom driverProperties). */
    public static Properties connectionProperties(Map<String, Object> c, Secrets s) {
        String type = str(c.get("type")).toUpperCase();
        String authModel = str(c.get("authModel")).toUpperCase();
        String user = str(c.get("user"));
        String password = s == null || s.password() == null ? "" : s.password();
        String sslKeyPassword = s == null || s.sslKeyPassword() == null ? "" : s.sslKeyPassword();
        String sslTrustPassword = s == null || s.sslTrustPassword() == null ? "" : s.sslTrustPassword();
        boolean ssl = boolVal(c.get("ssl"), false);

        Properties props = new Properties();
        boolean omitCreds = "OS".equals(authModel) || "WALLET".equals(authModel)
                || "WINDOWS_INTEGRATED".equals(authModel) || "AZURE_AD_MSI".equals(authModel)
                || "AZURE_AD_INTEGRATED".equals(authModel);

        if (!omitCreds && !user.isEmpty()) {
            props.put("user", user);
            if (!"PGPASS".equals(authModel) && !"TRUST".equals(authModel) && !"NO_AUTH".equals(authModel)) {
                props.put("password", password);
            } else if (!password.isEmpty()) {
                props.put("password", password);
            }
        }

        switch (type) {
            case "POSTGRESQL" -> {
                if ("KERBEROS".equals(authModel)) {
                    props.put("gssEncMode", "require");
                }
                if (ssl && !sslKeyPassword.isEmpty()) {
                    props.put("sslpassword", sslKeyPassword);
                }
            }
            case "MYSQL" -> {
                if (ssl && !sslKeyPassword.isEmpty()) {
                    props.put("sslKeyPassphrase", sslKeyPassword);
                }
                String trustStore = str(c.get("sslTrustStore"));
                if (ssl && !trustStore.isEmpty()) {
                    props.put("trustCertificateKeyStoreUrl", trustStore);
                    if (!sslTrustPassword.isEmpty()) props.put("trustCertificateKeyStorePassword", sslTrustPassword);
                }
            }
            case "SQLSERVER" -> {
                switch (authModel) {
                    case "WINDOWS_NTLM" -> {
                        props.put("integratedSecurity", "true");
                        props.put("authenticationScheme", "NTLM");
                        String domain = str(c.get("domain"));
                        if (!domain.isEmpty()) props.put("domain", domain);
                    }
                    case "WINDOWS_INTEGRATED" -> props.put("integratedSecurity", "true");
                    case "KERBEROS" -> {
                        props.put("integratedSecurity", "true");
                        props.put("authenticationScheme", "JavaKerberos");
                        String spn = str(c.get("serverSpn"));
                        if (!spn.isEmpty()) props.put("serverSpn", spn);
                    }
                    case "AZURE_AD_PASSWORD" -> props.put("authentication", "ActiveDirectoryPassword");
                    case "AZURE_AD_INTEGRATED" -> props.put("authentication", "ActiveDirectoryIntegrated");
                    case "AZURE_AD_SERVICE_PRINCIPAL" -> props.put("authentication", "ActiveDirectoryServicePrincipal");
                    case "AZURE_AD_MSI" -> props.put("authentication", "ActiveDirectoryMSI");
                    default -> { }
                }
                if (!sslKeyPassword.isEmpty()) props.put("sslKeystorePassword", sslKeyPassword);
                if (!sslTrustPassword.isEmpty()) props.put("trustStorePassword", sslTrustPassword);
            }
            case "ORACLE" -> {
                String role = str(c.get("oracleRole")).toUpperCase();
                if (!role.isEmpty() && !"NORMAL".equals(role)) {
                    props.put("internal_logon", role.toLowerCase());
                }
                String tnsAdmin = str(c.get("tnsAdmin"));
                if (!tnsAdmin.isEmpty()) props.put("oracle.net.tns_admin", tnsAdmin);
                if ("KERBEROS".equals(authModel)) {
                    props.put("oracle.net.authentication_services", "(KERBEROS5)");
                    props.put("oracle.net.kerberos5_mutual_authentication", "true");
                }
                String wallet = str(c.get("sslWallet"));
                if (!wallet.isEmpty()) {
                    props.put("oracle.net.wallet_location", wallet);
                    if (!sslKeyPassword.isEmpty()) props.put("oracle.net.wallet_password", sslKeyPassword);
                }
                String trustStore = str(c.get("sslTrustStore"));
                if (!trustStore.isEmpty()) {
                    props.put("javax.net.ssl.trustStore", trustStore);
                    if (!sslTrustPassword.isEmpty()) props.put("javax.net.ssl.trustStorePassword", sslTrustPassword);
                }
                String keyStore = str(c.get("sslKeyStore"));
                if (!keyStore.isEmpty()) {
                    props.put("javax.net.ssl.keyStore", keyStore);
                    if (!sslKeyPassword.isEmpty()) props.put("javax.net.ssl.keyStorePassword", sslKeyPassword);
                }
                if (c.containsKey("oracleSslServerDnMatch") && c.get("oracleSslServerDnMatch") != null) {
                    props.put("oracle.net.ssl_server_dn_match", String.valueOf(boolVal(c.get("oracleSslServerDnMatch"), true)));
                }
                String dn = str(c.get("oracleSslServerCertDn"));
                if (!dn.isEmpty()) props.put("oracle.net.ssl_server_cert_dn", dn);
                int connectTimeout = intVal(c.get("connectTimeout"), 0);
                if (connectTimeout > 0) {
                    props.put("oracle.net.CONNECT_TIMEOUT", String.valueOf(connectTimeout * 1000));
                }
            }
            default -> { }
        }

        // Custom Driver Properties (applied last so explicit user overrides win)
        if (c.get("driverProperties") instanceof Map<?, ?> rawProps) {
            for (Map.Entry<?, ?> e : rawProps.entrySet()) {
                String k = e.getKey() == null ? "" : String.valueOf(e.getKey()).trim();
                if (!k.isEmpty() && e.getValue() != null) {
                    props.put(k, String.valueOf(e.getValue()));
                }
            }
        }
        return props;
    }

    /** Dialect-appropriate ping query for testing connections. */
    public static String testQuery(String type) {
        return "ORACLE".equalsIgnoreCase(type) ? "SELECT 1 FROM DUAL" : "SELECT 1";
    }

    /** sslmode value for PostgreSQL: disable | allow | prefer | require | verify-ca | verify-full */
    private static String pgSslMode(Map<String, Object> c) {
        String m = str(c.get("sslMode")).toLowerCase();
        return switch (m) {
            case "disable" -> "disable";
            case "allow" -> "allow";
            case "prefer" -> "prefer";
            case "verify-ca", "verify_ca", "ca" -> "verify-ca";
            case "verify-full", "verify_full", "full" -> "verify-full";
            default -> "require";
        };
    }

    /** sslMode value for MySQL: DISABLED | PREFERRED | REQUIRED | VERIFY_CA | VERIFY_IDENTITY */
    private static String mysqlSslMode(Map<String, Object> c) {
        String m = str(c.get("sslMode")).toUpperCase();
        return switch (m) {
            case "DISABLED", "DISABLE" -> "DISABLED";
            case "PREFERRED", "PREFER" -> "PREFERRED";
            case "VERIFY_CA", "VERIFY-CA" -> "VERIFY_CA";
            case "VERIFY_IDENTITY", "VERIFY-IDENTITY", "VERIFY_FULL", "VERIFY-FULL" -> "VERIFY_IDENTITY";
            default -> "REQUIRED";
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

    public Secrets loadSecrets(String connectionId) {
        return new Secrets(
                store.getPassword(connectionId),
                store.getSslKeyPassword(connectionId),
                store.getSslTrustPassword(connectionId),
                store.getSshPassword(connectionId),
                store.getSshPrivateKey(connectionId),
                store.getSshPassphrase(connectionId)
        );
    }

    /** Opens a fresh connection (without SSH tunnel lifecycle management; prefer withConnection). */
    public Connection open(String connectionId) throws Exception {
        Map<String, Object> c = store.get(connectionId);
        if (c == null) throw new IllegalArgumentException("Conexão não encontrada: " + connectionId);
        return openRaw(c, loadSecrets(connectionId), null, 0);
    }

    private Connection openRaw(Map<String, Object> c, Secrets s, String hostOverride, int portOverride) throws Exception {
        String type = str(c.get("type")).toUpperCase();
        try {
            Class.forName(driverClass(type));
        } catch (ClassNotFoundException e) {
            throw new IllegalStateException("Driver JDBC não disponível para " + type + ".", e);
        }
        String url = jdbcUrl(c, hostOverride, portOverride);
        Properties props = connectionProperties(c, s);
        Connection conn = DriverManager.getConnection(url, props);
        boolean readOnly = boolVal(c.get("readOnly"), false);
        boolean autoCommit = boolVal(c.get("autoCommit"), true);
        try {
            if (readOnly) conn.setReadOnly(true);
        } catch (Exception ignored) { /* some drivers ignore setReadOnly */ }
        conn.setAutoCommit(autoCommit);
        return conn;
    }

    /**
     * Opens a stored connection (and SSH tunnel if configured), runs the operation,
     * and closes both connection and tunnel cleanly.
     */
    public <T> T withConnection(String connectionId, SqlOperation<T> op) throws Exception {
        Map<String, Object> c = store.get(connectionId);
        if (c == null) throw new IllegalArgumentException("Conexão não encontrada: " + connectionId);
        return withConnectionConfig(c, loadSecrets(connectionId), op);
    }

    /** Opens an arbitrary connection config (used for both saved connections and test-draft). */
    public <T> T withConnectionConfig(Map<String, Object> c, Secrets s, SqlOperation<T> op) throws Exception {
        SshTunnel tunnel = null;
        String hostOverride = null;
        int portOverride = 0;
        if (boolVal(c.get("sshEnabled"), false)) {
            String targetHost = str(c.get("host"));
            int targetPort = intVal(c.get("port"), 0);
            tunnel = SshTunnel.open(c, targetHost, targetPort,
                    s.sshPassword(), s.sshPrivateKey(), s.sshPassphrase());
            hostOverride = "127.0.0.1";
            portOverride = tunnel.localPort();
        }
        try (SshTunnel ignoredTunnel = tunnel;
             Connection conn = openRaw(c, s, hostOverride, portOverride)) {
            return op.run(conn);
        }
    }

    private static void addParam(List<String> q, String key, String value) {
        if (!value.isEmpty()) q.add(key + "=" + urlEncode(value));
    }

    private static String str(Object o) { return o == null ? "" : String.valueOf(o).trim(); }

    private static boolean boolVal(Object o, boolean def) {
        if (o == null) return def;
        if (o instanceof Boolean b) return b;
        return Boolean.parseBoolean(String.valueOf(o));
    }

    private static int intVal(Object o, int def) {
        if (o instanceof Number n) return n.intValue();
        if (o == null) return def;
        try {
            String s = String.valueOf(o).trim();
            return s.isEmpty() ? def : Integer.parseInt(s);
        } catch (NumberFormatException e) { return def; }
    }

    private static String urlEncode(String s) {
        try {
            return java.net.URLEncoder.encode(s, java.nio.charset.StandardCharsets.UTF_8);
        } catch (Exception e) {
            return s;
        }
    }

    @FunctionalInterface
    public interface SqlOperation<T> {
        T run(Connection conn) throws Exception;
    }
}
