package ponto.tools.sql.adapter.out.jdbc;

import ponto.tools.shared.adapter.in.web.JsonMap;
import ponto.tools.shared.adapter.in.web.SecurityGuard;
import ponto.tools.shared.adapter.in.web.TokenUtil;
import ponto.tools.shared.application.port.out.SecretStorePort;
import ponto.tools.sql.adapter.out.export.ExportService;
import ponto.tools.sql.adapter.out.ssh.SshTunnel;
import ponto.tools.sql.adapter.out.storage.SqlStore;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class SmokeTest {

    @TempDir Path tmp;

    @Test
    void storeRoundTrip() throws Exception {
        SqlStore store = new SqlStore(tmp.resolve("connections.json"));
        Map<String, Object> c = Map.of(
                "name", "Test PG", "type", "POSTGRESQL",
                "host", "127.0.0.1", "port", 5432,
                "database", "ponto", "user", "postgres");
        Map<String, Object> saved = store.upsert(c);
        assertNotNull(saved.get("id"));
        assertEquals("Test PG", saved.get("name"));
        assertEquals("POSTGRESQL", saved.get("type"));
        assertTrue((Boolean) saved.get("secret"));

        // no password in the JSON
        String text = java.nio.file.Files.readString(tmp.resolve("connections.json"));
        assertFalse(text.contains("password"));

        // second upsert with same id replaces, does not duplicate
        saved.put("name", "Test PG 2");
        Map<String, Object> updated = store.upsert(saved);
        assertEquals("Test PG 2", updated.get("name"));
        assertEquals(1, store.connections().size());
    }

    @Test
    void splitStatements() {
        List<String> parts = JdbcExecutor.splitStatements(
                "SELECT 1; SELECT ';'; -- comment ;\nSELECT 2");
        assertEquals(3, parts.size());
        assertTrue(parts.get(1).contains("';'"));
    }

    @Test
    void csvExport() {
        Map<String, Object> row = Map.of("a", "1,5", "b", "x\"y");
        String out = ExportService.csv(List.of("a", "b"), List.of(row));
        assertTrue(out.contains("a,b"));
        assertTrue(out.contains("\"1,5\""));
        assertTrue(out.contains("\"x\"\"y\""));
    }

    @Test void sslUrlContainsVerifyFullAndCa() {
        var c = new java.util.HashMap<String, Object>();
        c.put("type", "POSTGRESQL");
        c.put("host", "db.example.com");
        c.put("port", 5432);
        c.put("database", "app");
        c.put("user", "app_user");
        c.put("ssl", true);
        c.put("sslMode", "verify-full");
        c.put("sslCaCert", "/etc/ssl/certs/ca.pem");
        var url = ConnectionManager.jdbcUrl(c);
        assertTrue(url.contains("sslmode=verify-full"), "url: " + url);
        assertTrue(url.contains("sslrootcert="), "url: " + url);
        assertFalse(url.contains("sslpassword"), "password must not be in URL");
    }

    @Test void sslUrlMysqlUsesSslMode() {
        var c = new java.util.HashMap<String, Object>();
        c.put("type", "MYSQL");
        c.put("host", "mysql.example.com");
        c.put("port", 3306);
        c.put("database", "app");
        c.put("user", "u");
        c.put("ssl", true);
        c.put("sslMode", "verify-identity");
        c.put("sslCaCert", "/etc/ssl/ca.pem");
        var url = ConnectionManager.jdbcUrl(c);
        assertTrue(url.contains("sslMode=VERIFY_IDENTITY"), "url: " + url);
        assertTrue(url.contains("sslRootCA="), "url: " + url);
    }

    @Test void sslUrlSqlserverEncrypts() {
        var c = new java.util.HashMap<String, Object>();
        c.put("type", "SQLSERVER");
        c.put("host", "sql.example.com");
        c.put("port", 1433);
        c.put("database", "app");
        c.put("user", "u");
        c.put("ssl", true);
        c.put("sslTrustServer", false);
        c.put("sslCaCert", "/etc/ssl/ca.pem");
        var url = ConnectionManager.jdbcUrl(c);
        assertTrue(url.contains("encrypt=true"), "url: " + url);
        assertTrue(url.contains("trustServerCertificate=false"), "url: " + url);
    }

    @Test
    void validationRejectsBadConnection() {
        SqlStore store = new SqlStore(tmp.resolve("c2.json"));
        assertThrows(IllegalArgumentException.class,
                () -> store.upsert(Map.of("name", "", "type", "POSTGRESQL", "host", "h", "port", 1, "user", "u")));
        assertThrows(IllegalArgumentException.class,
                () -> store.upsert(Map.of("name", "x", "type", "INFORMIX", "host", "h", "port", 1, "user", "u")));
    }
}
