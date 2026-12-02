package ponto.adapter.in.web;

import org.junit.jupiter.api.Test;
import ponto.bootstrap.PontoApplication;
import ponto.application.port.in.timesheet.RegisterEntryUseCase;
import ponto.application.port.in.timesheet.UpdateEntryUseCase;
import ponto.domain.model.*;
import ponto.adapter.out.persistence.Db;
import ponto.adapter.in.web.Json3;
import java.net.CookieManager;
import java.net.CookiePolicy;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import static org.junit.jupiter.api.Assertions.*;

/**
 * A16: proxy headers are honored only from trusted peers. An untrusted client
 * can not forge a client IP to dodge the login rate limit, and can not force
 * the Secure cookie.
 */
class TrustedProxyTest {

    @Test void loopbackSpecsMatchExactAndCidr() {
        TrustedProxy p = TrustedProxy.fromSpecs(java.util.List.of("127.0.0.0/8", "::1", "10.0.0.5"));
        assertTrue(p.allows("127.0.0.1"));
        assertTrue(p.allows("127.5.5.5"));
        assertTrue(p.allows("::1"));
        assertTrue(p.allows("10.0.0.5"));
        assertFalse(p.allows("10.0.0.6"));
        assertFalse(p.allows("8.8.8.8"));
        assertFalse(p.allows("::2"));
        assertFalse(p.allows("garbage"));
        assertFalse(p.allows(null));
    }

    @Test void malformedSpecsAreIgnored() {
        TrustedProxy p = TrustedProxy.fromSpecs(java.util.List.of("not-an-ip", "10.0.0.0/33"));
        assertFalse(p.allows("10.0.0.5"));
        assertFalse(p.allows("192.168.1.1"));
    }

    @Test void untrustedPeersHeadersAreIgnored() throws Exception {
        try (Db db = ponto.TestDb.open(java.nio.file.Files.createTempDirectory("proxy"))) {
            // Auth configured with an EMPTY trusted list: nothing is trusted, so
            // X-Forwarded-For / X-Forwarded-Proto must not be honored.
            Auth auth = new Auth("alice", "s3cret!", TrustedProxy.fromSpecs(java.util.List.of()));
            var app = new Web(new PontoApplication(db), 0, auth).application().start("127.0.0.1", 0);
            String base = "http://127.0.0.1:" + app.port();
            var jar = new CookieManager();
            jar.setCookiePolicy(CookiePolicy.ACCEPT_ALL);
            var client = HttpClient.newBuilder().cookieHandler(jar).build();
            try {
                // 5 wrong attempts, each with a DIFFERENT forged X-Forwarded-For
                for (int i = 0; i < 5; i++) {
                    var res = client.send(HttpRequest.newBuilder()
                                    .uri(URI.create(base + "/api/login"))
                                    .header("Content-Type", "application/json")
                                    .header("X-Forwarded-For", "203.0.113." + i)
                                    .POST(HttpRequest.BodyPublishers.ofString("{\"user\":\"a\",\"password\":\"b\"}"))
                                    .build(), HttpResponse.BodyHandlers.ofString());
                    assertEquals(401, res.statusCode());
                }
                // The 6th attempt must be rate-limited even though the forge moved each time.
                var limited = client.send(HttpRequest.newBuilder()
                                .uri(URI.create(base + "/api/login"))
                                .header("Content-Type", "application/json")
                                .header("X-Forwarded-For", "198.51.100.9")
                                .POST(HttpRequest.BodyPublishers.ofString("{\"user\":\"a\",\"password\":\"b\"}"))
                                .build(), HttpResponse.BodyHandlers.ofString());
                assertEquals(401, limited.statusCode());
                assertTrue(limited.body().contains("Muitas tentativas"), limited.body());

                // A trusted peer's X-Forwarded-Proto: https sets the Secure cookie;
                // an untrusted one must not.
                var untrusted = client.send(HttpRequest.newBuilder()
                                .uri(URI.create(base + "/api/login"))
                                .header("Content-Type", "application/json")
                                .header("X-Forwarded-Proto", "https")
                                .POST(HttpRequest.BodyPublishers.ofString("{\"user\":\"alice\",\"password\":\"s3cret!\"}"))
                                .build(), HttpResponse.BodyHandlers.ofString());
                String setCookie = untrusted.headers().firstValue("Set-Cookie").orElse("");
                assertFalse(setCookie.contains("Secure"), setCookie);
            } finally {
                app.stop();
            }
        }
    }

    @Test void trustedPeerHeadersAreHonored() throws Exception {
        try (Db db = ponto.TestDb.open(java.nio.file.Files.createTempDirectory("proxy"))) {
            Auth auth = new Auth("alice", "s3cret!"); // loopback trusted by default
            var app = new Web(new PontoApplication(db), 0, auth).application().start("127.0.0.1", 0);
            String base = "http://127.0.0.1:" + app.port();
            var client = HttpClient.newHttpClient();
            try {
                var res = client.send(HttpRequest.newBuilder()
                                .uri(URI.create(base + "/api/login"))
                                .header("Content-Type", "application/json")
                                .header("X-Forwarded-Proto", "https")
                                .POST(HttpRequest.BodyPublishers.ofString("{\"user\":\"alice\",\"password\":\"s3cret!\"}"))
                                .build(), HttpResponse.BodyHandlers.ofString());
                String setCookie = res.headers().firstValue("Set-Cookie").orElse("");
                assertTrue(setCookie.contains("Secure"), setCookie);
            } finally {
                app.stop();
            }
        }
    }
}
