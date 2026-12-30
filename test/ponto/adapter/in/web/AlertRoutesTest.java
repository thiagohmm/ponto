package ponto.adapter.in.web;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import ponto.TestDb;
import ponto.adapter.out.persistence.Db;
import ponto.bootstrap.PontoApplication;

import java.net.CookieManager;
import java.net.CookiePolicy;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** HTTP contract of the alerts center: list, settings round-trip, validation, auth, isolation. */
class AlertRoutesTest {
    @TempDir Path dir;
    private final HttpClient client = HttpClient.newHttpClient();
    private String base;

    private Map<?, ?> json(String body) { return new Json3().fromJsonString(body, Map.class); }

    @Test void alertsListSettingsRoundTripValidationAndIsolation() throws Exception {
        try (Db db = TestDb.open(dir)) {
            PontoApplication root = new PontoApplication(db);
            int a = root.companyId();
            int b = root.createCompany().execute("Empresa B", "", "", "", "").id();
            var app = new Web(root, 0).application().start("127.0.0.1", 0);
            base = "http://127.0.0.1:" + app.port();
            try {
                // Empty list + default settings.
                var view = json(get("/api/alerts?companyId=" + a));
                assertTrue(((List<?>) view.get("alerts")).isEmpty());
                Map<?, ?> s = (Map<?, ?>) view.get("settings");
                assertEquals(7, ((Number) s.get("ticketDays")).intValue());
                assertEquals(14, ((Number) s.get("cardStuckDays")).intValue());
                assertEquals(3, ((Number) s.get("blockDays")).intValue());

                // PUT persists and echoes the saved values.
                var saved = json(put("/api/alerts/settings?companyId=" + a,
                        "{\"ticketDays\":3,\"cardStuckDays\":20,\"blockDays\":1}"));
                assertEquals(3, ((Number) saved.get("ticketDays")).intValue());
                assertEquals(20, ((Number) saved.get("cardStuckDays")).intValue());
                assertEquals(1, ((Number) saved.get("blockDays")).intValue());
                Map<?, ?> after = (Map<?, ?>) json(get("/api/alerts?companyId=" + a)).get("settings");
                assertEquals(3, ((Number) after.get("ticketDays")).intValue());
                assertEquals(20, ((Number) after.get("cardStuckDays")).intValue());
                assertEquals(1, ((Number) after.get("blockDays")).intValue());

                // Isolation: company B keeps its own (default) thresholds.
                Map<?, ?> bSettings = (Map<?, ?>) json(get("/api/alerts?companyId=" + b)).get("settings");
                assertEquals(7, ((Number) bSettings.get("ticketDays")).intValue());
                assertEquals(14, ((Number) bSettings.get("cardStuckDays")).intValue());
                // ...and B can change its own without touching A.
                put("/api/alerts/settings?companyId=" + b, "{\"ticketDays\":30,\"cardStuckDays\":60,\"blockDays\":7}");
                Map<?, ?> aAgain = (Map<?, ?>) json(get("/api/alerts?companyId=" + a)).get("settings");
                assertEquals(3, ((Number) aAgain.get("ticketDays")).intValue());

                // Validation: out-of-range and missing fields -> 400, nothing saved.
                assertEquals(400, putStatus("/api/alerts/settings?companyId=" + a,
                        "{\"ticketDays\":0,\"cardStuckDays\":20,\"blockDays\":1}"));
                assertEquals(400, putStatus("/api/alerts/settings?companyId=" + a,
                        "{\"ticketDays\":3,\"cardStuckDays\":366,\"blockDays\":1}"));
                assertEquals(400, putStatus("/api/alerts/settings?companyId=" + a,
                        "{\"ticketDays\":3,\"cardStuckDays\":20}"));
                assertEquals(400, putStatus("/api/alerts/settings?companyId=" + a, "{}"));
                Map<?, ?> still = (Map<?, ?>) json(get("/api/alerts?companyId=" + a)).get("settings");
                assertEquals(3, ((Number) still.get("ticketDays")).intValue());

                // Missing companyId -> 400 (the before-filter demands it).
                assertEquals(400, getStatus("/api/alerts"));
            } finally { app.stop(); }
        }
    }

    @Test void alertsRequireLoginWhenAuthIsConfigured() throws Exception {
        try (Db db = TestDb.open(dir)) {
            var auth = new Auth("alice", "s3cret!");
            var app = new Web(new PontoApplication(db), 0, auth).application().start("127.0.0.1", 0);
            base = "http://127.0.0.1:" + app.port();
            try {
                assertEquals(401, getStatus("/api/alerts?companyId=1"));
                assertEquals(401, putStatus("/api/alerts/settings?companyId=1",
                        "{\"ticketDays\":7,\"cardStuckDays\":14,\"blockDays\":3}"));
                var jar = new CookieManager();
                jar.setCookiePolicy(CookiePolicy.ACCEPT_ALL);
                var session = HttpClient.newBuilder().cookieHandler(jar).build();
                var login = session.send(HttpRequest.newBuilder(URI.create(base + "/api/login"))
                                .POST(HttpRequest.BodyPublishers.ofString("{\"user\":\"alice\",\"password\":\"s3cret!\"}"))
                                .build(), HttpResponse.BodyHandlers.ofString());
                assertEquals(200, login.statusCode());
                assertEquals(200, getStatus(session, "/api/alerts?companyId=1"));
            } finally { app.stop(); }
        }
    }

    private String get(String path) throws Exception {
        return client.send(HttpRequest.newBuilder(URI.create(base + path)).build(), HttpResponse.BodyHandlers.ofString()).body();
    }

    private String put(String path, String body) throws Exception {
        return client.send(HttpRequest.newBuilder(URI.create(base + path))
                .header("Content-Type", "application/json")
                .PUT(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString()).body();
    }

    private int putStatus(String path, String body) throws Exception {
        return client.send(HttpRequest.newBuilder(URI.create(base + path))
                .header("Content-Type", "application/json")
                .PUT(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString()).statusCode();
    }

    private int getStatus(String path) throws Exception {
        return client.send(HttpRequest.newBuilder(URI.create(base + path)).build(), HttpResponse.BodyHandlers.ofString()).statusCode();
    }

    private int getStatus(HttpClient c, String path) throws Exception {
        return c.send(HttpRequest.newBuilder(URI.create(base + path)).build(), HttpResponse.BodyHandlers.ofString()).statusCode();
    }
}