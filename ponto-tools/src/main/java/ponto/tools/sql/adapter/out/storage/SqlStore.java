package ponto.tools.sql.adapter.out.storage;

import ponto.tools.shared.adapter.in.web.JsonMap;
import ponto.tools.shared.adapter.out.keychain.KeychainFactory;
import ponto.tools.shared.application.port.out.SecretStorePort;
import ponto.tools.sql.application.port.out.SqlProfileStorePort;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.locks.ReentrantReadWriteLock;

/**
 * Persists the connection list on disk. Default path:
 * {@code ~/.local/share/ponto-sql/connections.json}.
 *
 * Passwords and private keys never appear here: each connection carries
 * {@code secret: true} and secrets live in the OS keychain (or chmod-600
 * fallback file when the OS keychain is unavailable).
 */
public final class SqlStore implements SqlProfileStorePort {

    private static final String[] STRING_FIELDS = {
            // Mode / URL / Auth / Environment
            "connectionMode", "jdbcUrl", "authModel", "environment",
            // Oracle
            "oracleConnectBy", "oracleRole", "tnsAdmin", "oracleSslServerCertDn",
            // PostgreSQL
            "currentSchema", "applicationName", "sslFactory",
            // MySQL
            "serverTimezone", "zeroDateTimeBehavior", "enabledTlsProtocols",
            // SQL Server
            "instanceName", "domain", "serverSpn", "encrypt", "hostNameInCertificate", "applicationIntent",
            // SSL / TLS
            "sslMode", "sslProtocol", "sslCaCert", "sslClientCert", "sslClientKey",
            "sslWallet", "sslTrustStore", "sslKeyStore",
            // SSH Tunnel (non-secret)
            "sshHost", "sshUser", "sshAuthType", "sshPrivateKeyPath"
    };

    private static final String[] BOOL_FIELDS = {
            "ssl", "sslTrustServer", "oracleSslServerDnMatch",
            "allowPublicKeyRetrieval", "multiSubnetFailover",
            "readOnly", "autoCommit", "sshEnabled"
    };

    private static final String[] INT_FIELDS = {
            "connectTimeout", "queryTimeout",
            "sshPort", "sshLocalPort", "sshAliveIntervalMs", "sshConnectTimeoutMs"
    };

    private static final Set<String> USER_OPTIONAL_AUTH = Set.of(
            "OS", "WALLET", "WINDOWS_INTEGRATED", "AZURE_AD_MSI", "AZURE_AD_INTEGRATED",
            "NO_AUTH", "PGPASS", "KERBEROS"
    );

    private static final String[] SECRET_SUFFIXES = {
            "", ":sslkey", ":ssltrust", ":sshpass", ":sshkey", ":sshkeypass"
    };

    private final Path file;
    private final tools.jackson.databind.json.JsonMapper json = new tools.jackson.databind.json.JsonMapper();
    private final ReentrantReadWriteLock lock = new ReentrantReadWriteLock();
    private volatile long revision;

    private Path passwordFile() {
        return file.resolveSibling("passwords.json");
    }

    public SqlStore(Path file) {
        this.file = file;
        this.revision = Files.exists(file) ? file.toFile().lastModified() : 0L;
    }

    public static SqlStore defaultStore() {
        return new SqlStore(defaultPath());
    }

    public static Path defaultPath() {
        String override = System.getenv("PONTO_SQL_DATA");
        if (override != null && !override.isBlank()) {
            return Path.of(override.trim()).resolve("connections.json");
        }
        String home = System.getProperty("user.home", ".");
        String os = System.getProperty("os.name", "").toLowerCase();
        Path dir;
        if (os.contains("win")) {
            String local = System.getenv("LOCALAPPDATA");
            dir = (local != null && !local.isBlank())
                    ? Path.of(local, "ponto-sql")
                    : Path.of(home, ".ponto-sql");
        } else {
            dir = Path.of(home, ".local", "share", "ponto-sql");
        }
        return dir.resolve("connections.json");
    }

    public Path path() { return file; }

    public long revision() { return revision; }

    @SuppressWarnings("unchecked")
    public Map<String, Object> load() throws IOException {
        lock.readLock().lock();
        try {
            if (!Files.isRegularFile(file)) return empty();
            String text = Files.readString(file, StandardCharsets.UTF_8);
            if (text.isBlank()) return empty();
            Map<String, Object> data = json.readValue(text, Map.class);
            if (data == null) data = empty();
            data.put("revision", revision);
            return data;
        } finally {
            lock.readLock().unlock();
        }
    }

    public Map<String, Object> empty() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("connections", List.of());
        out.put("revision", revision);
        return out;
    }

    /** Returns connections with their secrets included (for encryption before sync). */
    public List<Map<String, Object>> connectionsWithSecrets() throws IOException {
        List<Map<String, Object>> conns = connections();
        for (Map<String, Object> c : conns) {
            String id = String.valueOf(c.get("id"));
            String pwd = getSecret(id, "");
            if (pwd != null && !pwd.isEmpty()) c.put("password", pwd);
            String sslKeyPwd = getSecret(id, ":sslkey");
            if (sslKeyPwd != null && !sslKeyPwd.isEmpty()) c.put("sslKeyPassword", sslKeyPwd);
            String sslTrustPwd = getSecret(id, ":ssltrust");
            if (sslTrustPwd != null && !sslTrustPwd.isEmpty()) c.put("sslTrustPassword", sslTrustPwd);
            String sshPwd = getSecret(id, ":sshpass");
            if (sshPwd != null && !sshPwd.isEmpty()) c.put("sshPassword", sshPwd);
            String sshKey = getSecret(id, ":sshkey");
            if (sshKey != null && !sshKey.isEmpty()) c.put("sshPrivateKey", sshKey);
            String sshPass = getSecret(id, ":sshkeypass");
            if (sshPass != null && !sshPass.isEmpty()) c.put("sshPassphrase", sshPass);
        }
        return conns;
    }

    public List<Map<String, Object>> connections() throws IOException {
        @SuppressWarnings("unchecked")
        List<Object> raw = (List<Object>) load().getOrDefault("connections", List.of());
        List<Map<String, Object>> out = new ArrayList<>();
        for (Object o : raw) {
            if (o instanceof Map<?, ?> m) {
                @SuppressWarnings("unchecked")
                Map<String, Object> mm = (Map<String, Object>) m;
                out.add(new LinkedHashMap<>(mm));
            }
        }
        return out;
    }

    public Map<String, Object> get(String id) throws IOException {
        for (Map<String, Object> c : connections()) {
            if (id.equals(c.get("id"))) return c;
        }
        return null;
    }

    public Map<String, Object> upsert(Map<String, Object> connection) throws IOException {
        if (connection == null) throw new IllegalArgumentException("Conexão vazia.");
        String id = str(connection.get("id"));
        if (id.isEmpty()) id = UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        String name = str(connection.get("name"));
        if (name.isEmpty()) throw new IllegalArgumentException("Nome obrigatório.");
        String type = str(connection.get("type")).toUpperCase();
        if (!List.of("POSTGRESQL", "MYSQL", "ORACLE", "SQLSERVER").contains(type)) {
            throw new IllegalArgumentException("Tipo de banco não suportado: " + type);
        }

        String mode = str(connection.get("connectionMode")).toUpperCase();
        if (mode.isEmpty()) mode = "HOST";
        String oracleConnectBy = str(connection.get("oracleConnectBy")).toUpperCase();
        if ("ORACLE".equals(type) && "CUSTOM".equals(oracleConnectBy)) mode = "URL";

        String jdbcUrl = str(connection.get("jdbcUrl"));
        String host = str(connection.get("host"));
        String database = str(connection.get("database"));
        int port = parsePort(connection.get("port"), 0);

        boolean isUrlMode = "URL".equals(mode);
        boolean isOracleTns = "ORACLE".equals(type) && "TNS".equals(oracleConnectBy);
        if (isUrlMode) {
            if (jdbcUrl.isEmpty() || !jdbcUrl.toLowerCase().startsWith("jdbc:")) {
                throw new IllegalArgumentException("URL JDBC inválida (deve começar com jdbc:).");
            }
        } else if (isOracleTns) {
            if (database.isEmpty()) {
                throw new IllegalArgumentException("Alias TNS obrigatório para conexão Oracle TNS.");
            }
        } else {
            if (host.isEmpty()) throw new IllegalArgumentException("Host obrigatório.");
            if (port < 1 || port > 65535) throw new IllegalArgumentException("Porta inválida: " + port);
        }

        String authModel = str(connection.get("authModel")).toUpperCase();
        String user = str(connection.get("user"));
        if (user.isEmpty() && !isUrlMode && !USER_OPTIONAL_AUTH.contains(authModel)) {
            throw new IllegalArgumentException("Usuário obrigatório.");
        }

        Map<String, Object> stored = new LinkedHashMap<>();
        stored.put("id", id);
        stored.put("name", name);
        stored.put("type", type);
        stored.put("connectionMode", mode);
        stored.put("host", host);
        stored.put("port", port);
        stored.put("database", database);
        stored.put("user", user);
        stored.put("key", id);
        stored.put("secret", true);

        for (String field : STRING_FIELDS) {
            if ("connectionMode".equals(field)) continue;
            String v = str(connection.get(field));
            if (!v.isEmpty()) stored.put(field, v);
        }
        for (String field : BOOL_FIELDS) {
            if (connection.containsKey(field) && connection.get(field) != null) {
                Object raw = connection.get(field);
                stored.put(field, raw instanceof Boolean b ? b : Boolean.parseBoolean(String.valueOf(raw)));
            }
        }
        if (!stored.containsKey("ssl")) stored.put("ssl", false);
        if (!stored.containsKey("autoCommit")) stored.put("autoCommit", true);

        for (String field : INT_FIELDS) {
            if (connection.containsKey(field) && connection.get(field) != null && !str(connection.get(field)).isEmpty()) {
                int v = parseInt(connection.get(field), 0, field);
                if (v >= 0) stored.put(field, v);
            }
        }

        // Custom JDBC Driver Properties (key -> value)
        if (connection.get("driverProperties") instanceof Map<?, ?> rawProps) {
            Map<String, String> cleanProps = new LinkedHashMap<>();
            for (Map.Entry<?, ?> e : rawProps.entrySet()) {
                String k = e.getKey() == null ? "" : String.valueOf(e.getKey()).trim();
                if (!k.isEmpty()) {
                    cleanProps.put(k, e.getValue() == null ? "" : String.valueOf(e.getValue()));
                }
            }
            if (!cleanProps.isEmpty()) stored.put("driverProperties", cleanProps);
        }

        lock.writeLock().lock();
        try {
            List<Map<String, Object>> all = new ArrayList<>();
            List<Map<String, Object>> current = connections();
            for (Map<String, Object> c : current) {
                if (!id.equals(c.get("id"))) all.add(c);
            }
            all.add(stored);
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("connections", all);
            data.put("revision", revision);
            saveUnsafe(data);

            // Persist any provided secrets in OS keychain (or chmod-600 fallback).
            // Blank/omitted secrets preserve existing stored values during edits.
            storeSecretIfPresent(id, "", connection.get("password"));
            storeSecretIfPresent(id, ":sslkey", connection.get("sslKeyPassword"));
            storeSecretIfPresent(id, ":ssltrust", connection.get("sslTrustPassword"));
            storeSecretIfPresent(id, ":sshpass", connection.get("sshPassword"));
            storeSecretIfPresent(id, ":sshkey", connection.get("sshPrivateKey"));
            storeSecretIfPresent(id, ":sshkeypass", connection.get("sshPassphrase"));
            return stored;
        } finally {
            lock.writeLock().unlock();
        }
    }

    private void storeSecretIfPresent(String id, String suffix, Object raw) throws IOException {
        if (raw == null) return;
        String value = String.valueOf(raw);
        if (value.isBlank()) return;
        String account = id + suffix;
        if (KeychainFactory.defaultKeychain().available()) {
            KeychainFactory.defaultKeychain().put(SecretStorePort.SQL_SERVICE, account, value);
        } else {
            putPasswordFile(account, value);
        }
    }

    public void delete(String id) throws IOException {
        lock.writeLock().lock();
        try {
            List<Map<String, Object>> all = new ArrayList<>();
            for (Map<String, Object> c : connections()) {
                if (!id.equals(c.get("id"))) all.add(c);
            }
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("connections", all);
            data.put("revision", revision);
            saveUnsafe(data);
            for (String suffix : SECRET_SUFFIXES) {
                String account = id + suffix;
                try { KeychainFactory.defaultKeychain().delete(SecretStorePort.SQL_SERVICE, account); } catch (Exception ignored) { }
                deletePasswordFile(account);
            }
        } finally {
            lock.writeLock().unlock();
        }
    }

    public String getSecret(String id, String suffix) {
        if (id == null || id.isBlank()) return null;
        String account = id + suffix;
        if (KeychainFactory.defaultKeychain().available()) {
            String v = KeychainFactory.defaultKeychain().get(SecretStorePort.SQL_SERVICE, account);
            if (v != null) return v;
        }
        return getPasswordFile(account);
    }

    public String getPassword(String id) { return getSecret(id, ""); }
    public String getSslKeyPassword(String id) { return getSecret(id, ":sslkey"); }
    public String getSslTrustPassword(String id) { return getSecret(id, ":ssltrust"); }
    public String getSshPassword(String id) { return getSecret(id, ":sshpass"); }
    public String getSshPrivateKey(String id) { return getSecret(id, ":sshkey"); }
    public String getSshPassphrase(String id) { return getSecret(id, ":sshkeypass"); }

    private static String str(Object o) { return o == null ? "" : String.valueOf(o).trim(); }

    private static int parsePort(Object raw, int def) {
        if (raw == null || str(raw).isEmpty()) return def;
        try { return Integer.parseInt(str(raw)); }
        catch (NumberFormatException e) { throw new IllegalArgumentException("Porta inválida."); }
    }

    private static int parseInt(Object raw, int def, String field) {
        if (raw instanceof Number n) return n.intValue();
        try { return Integer.parseInt(str(raw)); }
        catch (NumberFormatException e) { throw new IllegalArgumentException("Valor inteiro inválido em " + field + "."); }
    }

    @SuppressWarnings("unchecked")
    private synchronized void putPasswordFile(String id, String password) throws IOException {
        Path f = passwordFile();
        Map<String, Object> all = new LinkedHashMap<>();
        if (Files.isRegularFile(f)) {
            String text = Files.readString(f, StandardCharsets.UTF_8);
            if (!text.isBlank()) {
                Map<String, Object> parsed = json.readValue(text, Map.class);
                if (parsed != null) all.putAll(parsed);
            }
        }
        all.put(id, password);
        Path tmp = f.resolveSibling(f.getFileName() + ".tmp");
        Files.createDirectories(f.getParent());
        Files.write(tmp, json.writerWithDefaultPrettyPrinter().writeValueAsBytes(all));
        try {
            Files.move(tmp, f, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException atomic) {
            Files.move(tmp, f, StandardCopyOption.REPLACE_EXISTING);
        }
        try {
            Files.setPosixFilePermissions(f, java.util.Set.of(
                    java.nio.file.attribute.PosixFilePermission.OWNER_READ,
                    java.nio.file.attribute.PosixFilePermission.OWNER_WRITE));
        } catch (UnsupportedOperationException ignored) { }
    }

    @SuppressWarnings("unchecked")
    private synchronized String getPasswordFile(String id) {
        Path f = passwordFile();
        try {
            if (!Files.isRegularFile(f)) return null;
            Map<String, Object> all = json.readValue(Files.readString(f, StandardCharsets.UTF_8), Map.class);
            Object v = all == null ? null : all.get(id);
            return v == null ? null : String.valueOf(v);
        } catch (Exception e) {
            return null;
        }
    }

    private void deletePasswordFile(String id) {
        Path f = passwordFile();
        try {
            if (!Files.isRegularFile(f)) return;
            @SuppressWarnings("unchecked")
            Map<String, Object> all = json.readValue(Files.readString(f, StandardCharsets.UTF_8), Map.class);
            if (all != null && all.remove(id) != null) {
                Path tmp = f.resolveSibling(f.getFileName() + ".tmp");
                Files.write(tmp, json.writerWithDefaultPrettyPrinter().writeValueAsBytes(all));
                Files.move(tmp, f, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (Exception ignored) { }
    }

    public Map<String, Object> save(Map<String, Object> data) throws IOException {
        lock.writeLock().lock();
        try {
            return saveUnsafe(data);
        } finally {
            lock.writeLock().unlock();
        }
    }

    private Map<String, Object> saveUnsafe(Map<String, Object> data) throws IOException {
        if (data == null) throw new IllegalArgumentException("Dados vazios.");
        Files.createDirectories(file.getParent());
        Map<String, Object> copy = new LinkedHashMap<>(data);
        copy.remove("revision");
        Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
        byte[] bytes = json.writerWithDefaultPrettyPrinter().writeValueAsBytes(copy);
        Files.write(tmp, bytes);
        try {
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException atomic) {
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
        }
        revision = System.currentTimeMillis();
        copy.put("revision", revision);
        return copy;
    }
}
