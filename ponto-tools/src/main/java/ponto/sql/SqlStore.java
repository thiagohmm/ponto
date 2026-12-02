package ponto.sql;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.locks.ReentrantReadWriteLock;

/**
 * Persists the connection list on disk. Default path:
 * {@code ~/.local/share/ponto-sql/connections.json}.
 *
 * Passwords never appear here: each connection carries {@code secret: true} and
 * a stable {@code key} under which the secret lives in the OS keychain.
 */
public final class SqlStore {

    private final Path file;
    private final tools.jackson.databind.json.JsonMapper json = new tools.jackson.databind.json.JsonMapper();
    private final ReentrantReadWriteLock lock = new ReentrantReadWriteLock();
    private volatile long revision;

    /**
     * When the OS keychain is unavailable (headless Linux without secret-tool,
     * restricted Windows, …) passwords are stored in a sidecar file next to the
     * connections file, chmod 600. Documented fallback — the keychain remains
     * the preferred store.
     */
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
        String id = String.valueOf(connection.getOrDefault("id", "")).trim();
        if (id.isEmpty()) id = UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        String name = String.valueOf(connection.getOrDefault("name", "")).trim();
        if (name.isEmpty()) throw new IllegalArgumentException("Nome obrigatório.");
        String type = String.valueOf(connection.getOrDefault("type", "")).trim().toUpperCase();
        if (!List.of("POSTGRESQL", "MYSQL", "ORACLE", "SQLSERVER").contains(type)) {
            throw new IllegalArgumentException("Tipo de banco não suportado: " + type);
        }
        String host = String.valueOf(connection.getOrDefault("host", "")).trim();
        if (host.isEmpty()) throw new IllegalArgumentException("Host obrigatório.");
        int port = 0;
        Object portRaw = connection.get("port");
        try { port = portRaw == null ? 0 : Integer.parseInt(String.valueOf(portRaw).trim()); }
        catch (NumberFormatException e) { throw new IllegalArgumentException("Porta inválida."); }
        if (port < 1 || port > 65535) throw new IllegalArgumentException("Porta inválida: " + port);
        String database = String.valueOf(connection.getOrDefault("database", "")).trim();
        String user = String.valueOf(connection.getOrDefault("user", "")).trim();
        if (user.isEmpty()) throw new IllegalArgumentException("Usuário obrigatório.");
        String password = connection.get("password") == null ? null : String.valueOf(connection.get("password"));

        Map<String, Object> stored = new LinkedHashMap<>();
        stored.put("id", id);
        stored.put("name", name);
        stored.put("type", type);
        stored.put("host", host);
        stored.put("port", port);
        stored.put("database", database);
        stored.put("user", user);
        stored.put("key", id);
        stored.put("secret", true);

        Map<String, Object> existing = get(id); // outside the write lock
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
            // store password in keychain (fallback: local 600 file)
            if (password != null && !password.isBlank()) {
                if (Keychain.defaultKeychain().available()) {
                    Keychain.defaultKeychain().put(Keychain.SERVICE, id, password);
                } else {
                    putPasswordFile(id, password);
                }
            } else if (existing == null) {
                // nothing to store
            }
            return stored;
        } finally {
            lock.writeLock().unlock();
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
            try {
                Keychain.defaultKeychain().delete(Keychain.SERVICE, id);
            } catch (Exception ignored) { }
            deletePasswordFile(id);
        } finally {
            lock.writeLock().unlock();
        }
    }

    /** Reads the password for a connection from the OS keychain (fallback: local file). */
    public String getPassword(String id) {
        if (Keychain.defaultKeychain().available()) {
            String v = Keychain.defaultKeychain().get(Keychain.SERVICE, id);
            if (v != null) return v;
        }
        return getPasswordFile(id);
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
