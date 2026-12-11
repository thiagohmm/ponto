package ponto;

import ponto.adapter.out.persistence.Db;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Isolated PostgreSQL schemas for JUnit and CLI tests.
 *
 * Uses `$PONTO_TEST_PG` when set (e.g. CI service container), otherwise connects to
 * `127.0.0.1:55432/ponto_test` and boots a disposable `ponto-test-pg` Docker container
 * (`postgres:16-alpine` on tmpfs) on demand when needed.
 */
public final class TestDb {

    private static final String DEFAULT_CONTAINER = "ponto-test-pg";
    private static final String DEFAULT_URL =
            "jdbc:postgresql://127.0.0.1:55432/ponto_test?user=ponto&password=ponto";

    private static final AtomicInteger SEQ = new AtomicInteger();
    private static volatile String resolvedBase;

    private TestDb() {}

    public static String baseUrl() {
        String b = resolvedBase;
        if (b != null) return b;
        synchronized (TestDb.class) {
            if (resolvedBase != null) return resolvedBase;
            String env = System.getenv("PONTO_TEST_PG");
            if (env != null && !env.isBlank()) {
                resolvedBase = env.startsWith("jdbc:") ? env : "jdbc:" + env;
                waitReady(resolvedBase, 15);
                return resolvedBase;
            }
            if (!canConnect(DEFAULT_URL)) startDockerPostgres();
            waitReady(DEFAULT_URL, 25);
            resolvedBase = DEFAULT_URL;
            return resolvedBase;
        }
    }

    /** Allocate a brand-new empty schema and return its JDBC URL. */
    public static String freshUrl() {
        String base = baseUrl();
        String schema = "t_" + ProcessHandle.current().pid() + "_" + SEQ.incrementAndGet();
        try (Connection c = DriverManager.getConnection(base);
             Statement st = c.createStatement()) {
            st.execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE");
            st.execute("CREATE SCHEMA " + schema);
        } catch (SQLException e) {
            throw new RuntimeException("TestDb schema setup failed: " + e.getMessage(), e);
        }
        return withSchema(base, schema);
    }

    public static Db open() {
        try {
            Path dir = Files.createTempDirectory("ponto-test-");
            return Db.open(dir, freshUrl());
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    public static Db open(Path dataDir) {
        return Db.open(dataDir, freshUrl());
    }

    public static String withSchema(String base, String schema) {
        char sep = base.contains("?") ? '&' : '?';
        return base + sep + "currentSchema=" + schema;
    }

    /** Drops the schema pointed to by the URL's currentSchema and restores <dump> into it. */
    public static void restoreDump(String jdbcUrl, Path dump) throws Exception {
        String schema = schemaOf(jdbcUrl);
        // Restore is all-or-nothing: drop the target schema first so no stale tables survive.
        try (var c = DriverManager.getConnection(jdbcUrl);
             var q = c.createStatement()) {
            if (!schema.isEmpty()) q.execute("DROP SCHEMA IF EXISTS \"" + schema + "\" CASCADE");
        }
        String pgUrl = Db.libpqUrl(jdbcUrl);
        ProcResult r;
        try {
            r = run("pg_restore", "--dbname=" + pgUrl, "--no-owner", "--no-privileges", dump.toString());
        } catch (java.io.IOException missing) {
            // No pg_restore on the host: fall through to the container fallback below.
            r = new ProcResult(127, "pg_restore não encontrado no host: " + missing.getMessage());
        }
        if (r.code == 0) return;
        // Client newer than the server (e.g. pg_dump 18 against PostgreSQL 16) stamps
        // `SET transaction_timeout = 0` into the archive; the older server rejects that
        // GUC but restores everything else. Tolerate exactly that error and nothing else.
        if (isBenignVersionSkew(r.output)) return;
        boolean ownsContainer = System.getenv("PONTO_TEST_PG") == null || System.getenv("PONTO_TEST_PG").isBlank();
        if (!ownsContainer) {
            // External/service database (CI): the host client is the only option — fail loudly.
            throw new IllegalStateException("pg_restore falhou (exit " + r.code + "):\n" + r.output);
        }
        // The container owns the database: restore with its version-matched pg_restore
        // (port 5432 is PostgreSQL's own port inside the container).
        String inner = pgUrl.replaceAll("@(127\\.0\\.0\\.1|localhost):\\d+/", "@127.0.0.1:5432/");
        String remote = "/tmp/ponto-restore.dump";
        ProcResult cp = run("docker", "cp", dump.toString(), containerName() + ":" + remote);
        if (cp.code != 0) throw new IllegalStateException("docker cp falhou (exit " + cp.code + "):\n" + cp.output);
        try {
            ProcResult rest = run("docker", "exec", containerName(),
                    "pg_restore", "--dbname=" + inner, "--no-owner", "--no-privileges", remote);
            if (rest.code != 0) throw new IllegalStateException("pg_restore no container falhou (exit " + rest.code + "):\n" + rest.output);
        } finally {
            run("docker", "exec", containerName(), "rm", "-f", remote);
        }
    }

    private record ProcResult(int code, String output) {}

    /** Runs a process capturing merged stdout+stderr (pipes are always drained). */
    private static ProcResult run(String... cmd) throws Exception {
        Process p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
        String out = new String(p.getInputStream().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        return new ProcResult(p.waitFor(), out);
    }

    /** True when the only pg_restore errors are the unknown `transaction_timeout` GUC. */
    private static boolean isBenignVersionSkew(String out) {
        if (!out.contains("transaction_timeout")) return false;
        for (String line : out.split("\n")) {
            if (line.startsWith("pg_restore: error")
                    && !line.contains("unrecognized configuration parameter \"transaction_timeout\"")) return false;
        }
        return true;
    }

    public static String schemaOf(String url) {
        int i = url.indexOf("currentSchema=");
        if (i < 0) return "public";
        String tail = url.substring(i + "currentSchema=".length());
        int amp = tail.indexOf('&');
        return amp < 0 ? tail : tail.substring(0, amp);
    }

    public static String containerName() {
        String env = System.getenv("PONTO_PG_CONTAINER");
        return (env != null && !env.isBlank()) ? env : DEFAULT_CONTAINER;
    }

    private static boolean canConnect(String url) {
        try (Connection c = DriverManager.getConnection(url)) {
            return true;
        } catch (SQLException e) {
            return false;
        }
    }

    private static void waitReady(String url, int seconds) {
        long deadline = System.currentTimeMillis() + seconds * 1000L;
        SQLException last = null;
        while (System.currentTimeMillis() < deadline) {
            try (Connection c = DriverManager.getConnection(url)) {
                return;
            } catch (SQLException e) {
                last = e;
                try { Thread.sleep(250); } catch (InterruptedException ie) { Thread.currentThread().interrupt(); break; }
            }
        }
        throw new RuntimeException("Postgres de teste indisponível em " + url
                + (last != null ? ": " + last.getMessage() : ""));
    }

    private static void startDockerPostgres() {
        try {
            new ProcessBuilder("docker", "rm", "-f", DEFAULT_CONTAINER)
                    .redirectErrorStream(true).start().waitFor();
            int code = new ProcessBuilder(
                    "docker", "run", "-d",
                    "--name", DEFAULT_CONTAINER,
                    "-p", "127.0.0.1:55432:5432",
                    "--tmpfs", "/var/lib/postgresql/data",
                    "-e", "POSTGRES_USER=ponto",
                    "-e", "POSTGRES_PASSWORD=ponto",
                    "-e", "POSTGRES_DB=ponto_test",
                    "-e", "TZ=America/Sao_Paulo",
                    "postgres:16-alpine")
                    .redirectErrorStream(true).start().waitFor();
            if (code != 0) throw new RuntimeException("docker run postgres:16-alpine retornou " + code);
        } catch (Exception e) {
            throw new RuntimeException("Não foi possível subir Postgres de teste via Docker "
                    + "(defina PONTO_TEST_PG ou inicie o Docker): " + e.getMessage(), e);
        }
    }

    /** CLI entry point for shell scripts (`smoke.sh`): prints a fresh schema URL. */
    public static void main(String[] args) {
        System.out.println(freshUrl());
    }
}
