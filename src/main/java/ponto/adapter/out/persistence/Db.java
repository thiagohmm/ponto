package ponto.adapter.out.persistence;

import ponto.application.port.out.ConfigStorePort;
import ponto.application.port.out.DatabaseInfoPort;
import ponto.application.port.out.TransactionPort;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import ponto.domain.exception.Problema;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;

/**
 * PostgreSQL bootstrap: resolves the JDBC URL, applies the session timezone,
 * runs the migrations, holds the connection pool (HikariCP) and stores the
 * tiny config table (worker name).
 *
 * <p>Connection handling: the pool keeps up to {@link #DEFAULT_POOL_SIZE}
 * connections (configurable via $PONTO_POOL). Every {@link #transaction} borrows
 * one connection, sets it up for the session (timezone, statement timeout) and
 * returns it on commit/rollback — so transactions never share a physical
 * connection and a broken connection is detected and discarded automatically.
 * The optional app-level {@link #lock} remains only for in-memory caches and
 * backups; database work is serialized by transactions, not by a global lock.
 */
public final class Db implements AutoCloseable, TransactionPort, ConfigStorePort, DatabaseInfoPort {

    public static final int DEFAULT_POOL_SIZE = 5;

    private final HikariDataSource ds;
    public final Object lock;
    private final Integer scopedCompany;
    public final String url;
    public final Path dataDir;
    public boolean fresh;

    /** Connection bound to the current thread's transaction; shared across root and scoped Db. */
    private ThreadLocal<Connection> current = new ThreadLocal<>();

    private Db(Path dir, String jdbcUrl) throws SQLException {
        dataDir = dir;
        dbDir();
        lock = new Object();
        scopedCompany = null;
        url = jdbcUrl;
        ds = new HikariDataSource(poolConfig(jdbcUrl));
        // Smoke-test the pool once at startup.
        try (var c = ds.getConnection(); var st = c.createStatement()) { st.execute("SELECT 1"); }
        boolean wasEmpty = !hasTable("cfg");
        try { Migrations.apply(this); }
        catch (RuntimeException e) { close(); throw e; }
        fresh = wasEmpty;
    }

    private HikariConfig poolConfig(String jdbcUrl) {
        HikariConfig cfg = new HikariConfig();
        cfg.setJdbcUrl(jdbcUrl);
        cfg.setPoolName("ponto");
        cfg.setMaximumPoolSize(poolSize());
        cfg.setMinimumIdle(1);
        cfg.setConnectionTimeout(30_000);
        cfg.setIdleTimeout(60_000);
        cfg.setMaxLifetime(30 * 60_000);
        cfg.setKeepaliveTime(30_000);
        // All `crea`/`upd` timestamps are stored as text in the session timezone
        // local time; pin it on every pooled connection.
        cfg.setConnectionInitSql("SET TIME ZONE '" + tz() + "'; SET statement_timeout = 60000");
        return cfg;
    }

    private static int poolSize() {
        String env = System.getenv("PONTO_POOL");
        if (env != null && !env.isBlank()) {
            try {
                int v = Integer.parseInt(env.trim());
                if (v >= 1 && v <= 50) return v;
            } catch (NumberFormatException ignored) { }
        }
        return DEFAULT_POOL_SIZE;
    }

    private void dbDir() { dataDir.toFile().mkdirs(); }

    /** The database URL: `--db=...` wins over $PONTO_DB, which wins over localhost. */
    static String resolve(String cliArg) {
        String raw = nz(cliArg, System.getenv("PONTO_DB"), "jdbc:postgresql://127.0.0.1:5432/ponto");
        if (raw.startsWith("jdbc:postgresql://")) return raw;
        // Convenience: a bare postgresql://host/db or host:port/db still works on the CLI.
        if (raw.startsWith("postgresql://")) return "jdbc:" + raw;
        return "jdbc:postgresql://" + raw;
    }

    /** Directory for auxiliary files (upload staging) — $PONTO_DATA_DIR, else ~/.local/share/ponto. */
    static Path dataDir() {
        String raw = nz(System.getenv("PONTO_DATA_DIR"),
                        System.getProperty("user.home") + "/.local/share/ponto");
        return Path.of(raw).toAbsolutePath();
    }

    static String tz() {
        String env = System.getenv("TZ");
        if (env != null && !env.isBlank()) return env.trim();
        return java.util.TimeZone.getDefault().getID();
    }

    public static Db open(String cliArg) {
        return open(dataDir(), cliArg);
    }

    public static Db open(Path dir, String cliArg) {
        try {
            return new Db(dir.toAbsolutePath(), resolve(cliArg));
        } catch (SQLException e) {
            throw new Problema("postgres: " + clean(e.getMessage()));
        }
    }

    private Db(Db source, int companyId) {
        ds = source.ds;
        url = source.url;
        dataDir = source.dataDir;
        fresh = source.fresh;
        lock = source.lock;
        scopedCompany = companyId;
        current = source.current;
    }

    public Db forCompany(int id) { return new Db(this, id); }
    public boolean scoped() { return scopedCompany != null; }

    /** The id stored in cfg `company`. Always set after {@link Migrations#apply}. */
    public int company() {
        if (scopedCompany != null) return scopedCompany;
        String v = cfg("company");
        if (v.isEmpty()) throw new Problema("sem empresa");
        try { return Integer.parseInt(v); }
        catch (NumberFormatException e) { throw new Problema("empresa: " + v); }
    }

    /**
     * Runs {@code work} in a database transaction, one independent transaction
     * per caller. Nested calls (a store method inside an outer transaction)
     * join the caller's transaction and are committed/rolled back by it.
     * The transaction holds a pooled connection — never shared across threads.
     */
    public <T> T transaction(java.util.function.Supplier<T> work) {
        Connection bound = current.get();
        if (bound != null) return work.get();
        Connection c;
        try {
            c = ds.getConnection();
        } catch (SQLException e) {
            throw new Problema("conexão: " + clean(e.getMessage()));
        }
        current.set(c);
        boolean owner = true;
        try {
            c.setAutoCommit(false);
            T result = work.get();
            if (owner) c.commit();
            return result;
        } catch (RuntimeException | SQLException | Error e) {
            if (owner) try { c.rollback(); } catch (SQLException suppressed) { e.addSuppressed(suppressed); }
            if (e instanceof RuntimeException runtime) throw runtime;
            if (e instanceof Error error) throw error;
            throw new Problema("transação: " + clean(e.getMessage()));
        } finally {
            owner = false;
            try { c.setAutoCommit(true); } catch (SQLException ignored) { /* reconnect on next use */ }
            current.remove();
            try { c.close(); } catch (SQLException ignored) { /* already gone */ }
        }
    }

    /** Overload for void work: {@code db.transaction(() -> { ... })}. */
    public void transaction(Runnable work) {
        Connection bound = current.get();
        if (bound != null) { work.run(); return; }
        transaction((java.util.function.Supplier<Object>) () -> { work.run(); return null; });
    }

    /**
     * Consistent snapshot via pg_dump (custom format). Postgres keeps no
     * on-disk data file, so a file copy is not an option here.
     */
    public void backup(Path target) {
        synchronized (lock) {
            try {
                Path abs = target.toAbsolutePath();
                if (abs.getParent() != null) abs.getParent().toFile().mkdirs();
                var out = ProcessBuilder.Redirect.to(abs.toFile());
                String pgUrl = libpqUrl(url);
                String schema = currentSchema(url);
                var cmd = new java.util.ArrayList<>(java.util.List.of(
                        "pg_dump", "--dbname=" + pgUrl, "--format=custom", "--no-password"));
                if (!schema.isEmpty()) { cmd.add("--schema=" + schema); }
                int code = -1;
                try {
                    code = new ProcessBuilder(cmd).redirectOutput(out).start().waitFor();
                } catch (java.io.IOException missing) {
                    String container = System.getenv("PONTO_PG_CONTAINER");
                    if (container != null && !container.isBlank()) {
                        String inContainer = pgUrl.replaceAll("@(127\\.0\\.0\\.1|localhost):\\d+/", "@127.0.0.1:5432/");
                        var dcmd = new java.util.ArrayList<>(java.util.List.of(
                                "docker", "exec", container,
                                "pg_dump", "--dbname=" + inContainer, "--format=custom", "--no-password"));
                        if (!schema.isEmpty()) { dcmd.add("--schema=" + schema); }
                        code = new ProcessBuilder(dcmd).redirectOutput(out).start().waitFor();
                    } else throw missing;
                }
                if (code != 0) throw new Problema("backup: pg_dump falhou (código " + code + ")");
            } catch (Problema e) { throw e; }
            catch (Exception e) { throw new Problema("backup: " + e.getMessage()); }
        }
    }

    /** Convert `jdbc:postgresql://host:port/db?user=u&password=p` to a libpq URI. */
    public static String libpqUrl(String jdbcUrl) {
        String raw = jdbcUrl.startsWith("jdbc:") ? jdbcUrl.substring(5) : jdbcUrl;
        int q = raw.indexOf('?');
        if (q < 0) return raw;
        String base = raw.substring(0, q);
        String user = "", pass = "";
        StringBuilder extra = new StringBuilder();
        for (String pair : raw.substring(q + 1).split("&")) {
            int eq = pair.indexOf('=');
            String k = eq < 0 ? pair : pair.substring(0, eq);
            String v = eq < 0 ? "" : pair.substring(eq + 1);
            if (k.equals("user")) user = v;
            else if (k.equals("password")) pass = v;
            else if (k.equals("currentSchema")) { /* handled via --schema */ }
            else extra.append(extra.isEmpty() ? '?' : '&').append(pair);
        }
        if (!user.isEmpty()) {
            int sl = base.indexOf("://") + 3;
            String creds = user + (pass.isEmpty() ? "" : ":" + pass) + "@";
            base = base.substring(0, sl) + creds + base.substring(sl);
        }
        return base + extra;
    }

    public static String currentSchema(String jdbcUrl) {
        int q = jdbcUrl.indexOf('?');
        if (q < 0) return "";
        for (String pair : jdbcUrl.substring(q + 1).split("&")) {
            if (pair.startsWith("currentSchema=")) return pair.substring("currentSchema=".length());
        }
        return "";
    }

    public boolean healthy() {
        try (var c = ds.getConnection(); var q = c.createStatement(); var rs = q.executeQuery("SELECT 1")) {
            return rs.next();
        } catch (SQLException e) { return false; }
    }

    /** One-off maintenance pass on the database. */
    public void vacuum() { exec("ANALYZE"); }

    /**
     * The connection for the current transaction. Must be called from inside
     * {@link #transaction} (directly or from a store method that wraps its
     * work in one); throws {@link IllegalStateException} otherwise.
     */
    public Connection conn() {
        Connection c = current.get();
        if (c == null) {
            throw new IllegalStateException("no transaction connection — call from inside db.transaction()");
        }
        return c;
    }

    public String cfg(String k) { return cfg(k, ""); }

    public String cfg(String k, String def) {
        return transaction(() -> {
            try (var q = conn().prepareStatement("SELECT v FROM cfg WHERE k = ?")) {
                q.setString(1, k);
                try (var rs = q.executeQuery()) { return rs.next() ? rs.getString(1) : def; }
            } catch (SQLException e) { throw new Problema("configuração: " + clean(e.getMessage())); }
        });
    }

    public void setCfg(String k, String v) {
        transaction(() -> {
            try (var q = conn().prepareStatement("INSERT INTO cfg(k,v) VALUES(?,?) ON CONFLICT(k) DO UPDATE SET v=excluded.v")) {
                q.setString(1, k);
                q.setString(2, v);
                q.executeUpdate();
            } catch (SQLException e) { throw new Problema("configuração: " + clean(e.getMessage())); }
        });
    }

    public void exec(String sql) {
        transaction(() -> {
            try (Statement st = conn().createStatement()) { st.execute(sql); }
            catch (SQLException e) { throw new Problema(clean(e.getMessage())); }
        });
    }

    /** The Postgres server actually in use. */
    public String version() {
        try (var c = ds.getConnection(); var st = c.createStatement()) {
            try (var rs = st.executeQuery("SELECT version()")) { return rs.next() ? rs.getString(1) : "?"; }
        } catch (SQLException e) { return "?"; }
    }

    public boolean hasTable(String table) {
        return transaction(() -> {
            try (var q = conn().prepareStatement("SELECT 1 FROM information_schema.tables "
                    + "WHERE table_schema = current_schema() AND table_name = ?")) {
                q.setString(1, table);
                try (var rs = q.executeQuery()) { return rs.next(); }
            } catch (SQLException e) { throw new Problema(clean(e.getMessage())); }
        });
    }

    boolean hasColumn(String table, String col) {
        return transaction(() -> {
            try (var q = conn().prepareStatement("SELECT 1 FROM information_schema.columns "
                    + "WHERE table_schema = current_schema() AND table_name = ? AND column_name = ?")) {
                q.setString(1, table);
                q.setString(2, col);
                try (var rs = q.executeQuery()) { return rs.next(); }
            } catch (SQLException e) { throw new Problema(clean(e.getMessage())); }
        });
    }

    public int migrationVersion() {
        return transaction(() -> {
            try (var q = conn().createStatement(); var rs = q.executeQuery("SELECT version FROM schema_migrations LIMIT 1")) {
                return rs.next() ? rs.getInt(1) : 0;
            } catch (SQLException e) { throw new Problema(clean(e.getMessage())); }
        });
    }

    @Override public void close() {
        if (scoped()) return;
        ds.close();
    }

    private static String nz(String... v) { for (String s : v) if (s != null && !s.isBlank()) return s; return ""; }

    /** Strip the JDBC driver's exception prefix noise. */
    static String clean(String s) {
        if (s == null) return "unknown error";
        int i = s.indexOf(": ");
        return i < 0 ? s : s.substring(i + 2);
    }

    @Override public <T> T execute(java.util.function.Supplier<T> work) { return transaction(work); }
    @Override public void executeVoid(Runnable work) { transaction(work); }
    @Override public String get(String key, String fallback) { return cfg(key, fallback); }
    @Override public void set(String key, String value) { setCfg(key, value); }
    @Override public String url() { return url; }
    @Override public java.nio.file.Path storageDir() { return dataDir; }
    @Override public int companyId() { return company(); }
}
