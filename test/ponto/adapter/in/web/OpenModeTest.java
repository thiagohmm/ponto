package ponto.adapter.in.web;

import org.junit.jupiter.api.Test;
import ponto.bootstrap.PontoApplication;
import ponto.application.port.in.timesheet.RegisterEntryUseCase;
import ponto.application.port.in.timesheet.UpdateEntryUseCase;
import ponto.domain.model.*;
import ponto.adapter.out.persistence.Db;
import static org.junit.jupiter.api.Assertions.*;

/**
 * A16: an unauthenticated instance must not expose itself by accident — it
 * binds to loopback unless the operator explicitly opted in.
 */
class OpenModeTest {

    @Test void withoutAuthBindsLoopbackUnlessOpenModeIsExplicit() {
        assertEquals("127.0.0.1", Web.bindPolicy(false, null, null));
        assertEquals("127.0.0.1", Web.bindPolicy(false, "0", null));
        assertEquals("127.0.0.1", Web.bindPolicy(false, "false", null));
        assertEquals("127.0.0.1", Web.bindPolicy(false, "", null));
        assertEquals("0.0.0.0", Web.bindPolicy(false, "1", null));
        assertEquals("0.0.0.0", Web.bindPolicy(false, "true", null));
        assertEquals("0.0.0.0", Web.bindPolicy(false, "yes", null));
        assertEquals("192.168.0.8", Web.bindPolicy(false, "1", "192.168.0.8"));
    }

    @Test void withAuthBindsAnywhereRegardlessOfOpenMode() {
        assertEquals("0.0.0.0", Web.bindPolicy(true, null, null));
        assertEquals("0.0.0.0", Web.bindPolicy(true, "0", null));
    }

    @Test void openModeInHealthReportsAuthState() throws Exception {
        // The app must say whether it is running with credentials, so a client
        // can detect an open instance instead of assuming it is protected.
        try (Db db = ponto.TestDb.open(java.nio.file.Files.createTempDirectory("open-mode"))) {
            PontoApplication svc = new PontoApplication(db);
            var app = new Web(svc, 0, null).application().start("127.0.0.1", 0);
            try {
                var client = java.net.http.HttpClient.newHttpClient();
                var res = client.send(java.net.http.HttpRequest.newBuilder()
                                .uri(java.net.URI.create("http://127.0.0.1:" + app.port() + "/api/health"))
                                .GET().build(),
                        java.net.http.HttpResponse.BodyHandlers.ofString());
                var map = new ponto.adapter.in.web.Json3().fromJsonString(res.body(), java.util.Map.class);
                @SuppressWarnings("unchecked") var m = (java.util.Map<String, Object>) map;
                assertEquals(Boolean.FALSE, m.get("auth"));
            } finally {
                app.stop();
            }
        }
    }
}
