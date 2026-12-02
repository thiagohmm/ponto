package ponto.tools.shared.adapter.in.web;

import ponto.tools.http.adapter.out.http.HttpExecutor;
import ponto.tools.http.adapter.out.http.RemoteSync;
import ponto.tools.http.domain.HttpModels;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Security guard tests: loopback-only hosts, Origin allow-list, per-process token,
 * and owner-only credentials on disk.
 */
class HttpSecurityTest {

    @Test
    void tokenIsGeneratedAndValidated() {
        String t = TokenUtil.generate();
        assertTrue(TokenUtil.isValid(t));
        assertEquals(43, t.length()); // 32 bytes → 43 base64url chars without padding
        assertFalse(TokenUtil.isValid("short"));
        assertFalse(TokenUtil.isValid(""));
        assertFalse(TokenUtil.isValid(null));
        assertFalse(TokenUtil.isValid("!!!!"));
        // Two tokens must never collide.
        assertNotEquals(TokenUtil.generate(), TokenUtil.generate());
    }

    @Test
    void guardAcceptsLoopbackHostOnPort() {
        var v = SecurityGuard.check("127.0.0.1:1984", "http://127.0.0.1:1984", "/", null, "x", 1984);
        assertTrue(v.ok(), v.error());
        v = SecurityGuard.check("localhost:1984", "http://localhost:1984", "/", null, "x", 1984);
        assertTrue(v.ok(), v.error());
        // WSL2 Windows browser reaching via localhost.
        v = SecurityGuard.check("localhost:1984", "http://localhost:1984/", "/", null, "x", 1984);
        assertTrue(v.ok(), v.error());
    }

    @Test
    void guardRejectsWrongHost() {
        var v = SecurityGuard.check("evil.com:1984", null, "/", null, "x", 1984);
        assertFalse(v.ok());
        v = SecurityGuard.check("127.0.0.1:1985", null, "/", null, "x", 1984);
        assertFalse(v.ok());
        v = SecurityGuard.check("evil.com", null, "/api/health", "x", "x", 1984);
        assertFalse(v.ok());
        v = SecurityGuard.check(null, null, "/", null, "x", 1984);
        assertFalse(v.ok());
    }

    @Test
    void guardRejectsForeignOrigin() {
        var v = SecurityGuard.check("127.0.0.1:1984", "https://evil.com", "/", null, "x", 1984);
        assertFalse(v.ok());
        v = SecurityGuard.check("127.0.0.1:1984", "http://127.0.0.1:9999", "/", null, "x", 1984);
        assertFalse(v.ok());
        v = SecurityGuard.check("127.0.0.1:1984", "not a url", "/", null, "x", 1984);
        assertFalse(v.ok());
        // Missing Origin is fine for same-origin and non-browser clients.
        v = SecurityGuard.check("127.0.0.1:1984", null, "/", null, "x", 1984);
        assertTrue(v.ok());
    }

    @Test
    void guardRequiresTokenOnApiOnly() {
        String token = TokenUtil.generate();
        // API without token → reject
        var v = SecurityGuard.check("127.0.0.1:1984", null, "/api/health", null, token, 1984);
        assertFalse(v.ok());
        // API with wrong token → reject
        v = SecurityGuard.check("127.0.0.1:1984", null, "/api/health", "wrong", token, 1984);
        assertFalse(v.ok());
        // API with correct token → accept
        v = SecurityGuard.check("127.0.0.1:1984", null, "/api/send", token, token, 1984);
        assertTrue(v.ok(), v.error());
        // Static assets don't need the token
        v = SecurityGuard.check("127.0.0.1:1984", null, "/app.js", null, token, 1984);
        assertTrue(v.ok());
        v = SecurityGuard.check("127.0.0.1:1984", null, "/", null, token, 1984);
        assertTrue(v.ok());
    }

    @Test
    void remoteConfigFileIsOwnerOnly(@TempDir Path dir) throws Exception {
        var remote = new RemoteSync(dir);
        remote.saveConfigInternal(new RemoteSync.Config("https://x.example", "user", "s3cr3t", 1, true));
        Path file = dir.resolve("remote.json");
        assertTrue(Files.exists(file));
        // POSIX: owner-only permissions. On non-POSIX this assertion may be skipped.
        try {
            Set<?> perms = Files.getPosixFilePermissions(file);
            assertEquals(Set.of(
                    java.nio.file.attribute.PosixFilePermission.OWNER_READ,
                    java.nio.file.attribute.PosixFilePermission.OWNER_WRITE), perms);
            // parent dir 700-ish (owner read/write/execute)
            Set<?> dirPerms = Files.getPosixFilePermissions(dir);
            assertTrue(dirPerms.contains(java.nio.file.attribute.PosixFilePermission.OWNER_WRITE));
            assertFalse(dirPerms.contains(java.nio.file.attribute.PosixFilePermission.GROUP_READ));
        } catch (UnsupportedOperationException e) {
            // Non-POSIX: skip permission assertions
        }
        // The saved file must contain the password in plaintext for local use
        // (that's how the client works), but not world-readable — asserted above.
        String text = Files.readString(file);
        assertTrue(text.contains("s3cr3t"));
    }

    @Test
    void streamingResponseIsTruncatedAtMaxBytes() throws Exception {
        assertTrue(HttpModels.DEFAULT_MAX_BYTES == 8L * 1024 * 1024);
        assertTrue(HttpExecutor.MAX_ALLOWED_BYTES >= HttpModels.DEFAULT_MAX_BYTES);

        // Serve a body bigger than the cap and verify truncation flags.
        var server = com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("127.0.0.1", 0), 0);
        byte[] big = new byte[100_000];
        java.util.Arrays.fill(big, (byte) 'x');
        server.createContext("/big", ex -> {
            ex.getResponseHeaders().add("Content-Type", "text/plain");
            ex.sendResponseHeaders(200, big.length);
            try (var os = ex.getResponseBody()) { os.write(big); }
        });
        server.start();
        try {
            var ex = new HttpExecutor();
            var res = ex.send(new HttpExecutor.Request(
                    "GET",
                    "http://127.0.0.1:" + server.getAddress().getPort() + "/big",
                    java.util.List.of(), "", true, 10, 10_000));
            assertNull(res.error());
            assertEquals(200, res.status());
            assertTrue(res.truncated(), "expected truncated flag");
            assertEquals(10_000, res.body().length());
            assertEquals(90_000, res.truncatedBytes());
        } finally {
            server.stop(0);
        }
    }
}
