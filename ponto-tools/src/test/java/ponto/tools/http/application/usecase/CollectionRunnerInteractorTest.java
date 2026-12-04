package ponto.tools.http.application.usecase;

import org.junit.jupiter.api.Test;
import ponto.tools.http.application.port.in.ManageKeychainSecretUseCase;
import ponto.tools.http.application.port.in.SendHttpRequestUseCase;
import ponto.tools.http.application.port.in.RunCollectionUseCase;
import ponto.tools.http.application.port.out.HttpClientPort;
import ponto.tools.http.application.port.out.JsonPort;
import ponto.tools.http.domain.HttpModels;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

class CollectionRunnerInteractorTest {

    /** Canned HTTP client: records requests, responds per URL. */
    static final class FakeHttp implements HttpClientPort {
        final List<HttpModels.HttpRequest> sent = new ArrayList<>();

        @Override
        public HttpModels.HttpResponse send(HttpModels.HttpRequest req) {
            sent.add(req);
            if (req.url().contains("/login")) {
                return resp(200, "{\"access_token\":\"tok-1\"}");
            }
            if (req.url().contains("/users")) {
                return resp(201, "{\"id\":\"u-9\"}");
            }
            return resp(404, "not found");
        }

        static HttpModels.HttpResponse resp(int status, String body) {
            return new HttpModels.HttpResponse(status, "OK", List.of(), body, false,
                    "application/json", 5, null, false, 0, body.length());
        }
    }

    static final class FakeSecrets implements ManageKeychainSecretUseCase {
        @Override public boolean available() { return false; }
        @Override public void put(String key, String value) { }
        @Override public void delete(String key) { }
        @Override public String resolveSecrets(String text, List<String> keys) { return text; }
    }

    static final class JacksonJson implements JsonPort {
        private final tools.jackson.databind.json.JsonMapper m = new tools.jackson.databind.json.JsonMapper();
        @Override public Object parse(String text) {
            try { return m.readValue(text, Object.class); } catch (Exception e) { return null; }
        }
    }

    private static Map<String, Object> collection() {
        Map<String, Object> col = new LinkedHashMap<>();
        col.put("folders", List.of(Map.of("id", "f1", "name", "Fluxo")));
        col.put("environments", List.of(Map.of("id", "env1", "variables", Map.of("base", "http://fake"))));
        col.put("activeEnvironmentId", "env1");
        col.put("collectionVariables", Map.of());
        col.put("items", List.of(
                Map.of("id", "r1", "name", "login", "method", "POST", "url", "{{base}}/login",
                        "folderId", "f1", "headers", List.of(), "body", "{}",
                        "extracts", List.of(Map.of("var", "token", "kind", "token")),
                        "tests", List.of(Map.of("target", "status", "op", "equals", "expected", "200"))),
                Map.of("id", "r2", "name", "criar", "method", "POST", "url", "{{base}}/users",
                        "folderId", "f1", "headers", List.of(Map.of("name", "Authorization", "value", "Bearer {{token}}")),
                        "tests", List.of(Map.of("target", "status", "op", "equals", "expected", "201"),
                                Map.of("target", "json", "op", "equals", "path", "id", "expected", "u-9"))),
                Map.of("id", "r3", "name", "sumir", "method", "GET", "url", "{{base}}/missing",
                        "folderId", "f1", "headers", List.of(),
                        "tests", List.of(Map.of("target", "status", "op", "equals", "expected", "200")))
        ));
        return col;
    }

    private static RunCollectionUseCase runner(FakeHttp http) {
        SendHttpRequestUseCase send = new SendHttpRequestInteractor(http, null, new FakeSecrets(), null,
                HttpModels.DEFAULT_MAX_BYTES, new JacksonJson());
        return new CollectionRunnerInteractor(new MapStore(collection()), send, new FakeSecrets(), new JacksonJson());
    }

    static final class MapStore implements ponto.tools.http.application.port.out.CollectionStorePort {
        private final Map<String, Object> data;
        MapStore(Map<String, Object> data) { this.data = data; }
        @Override public java.nio.file.Path path() { return null; }
        @Override public long revision() { return 1; }
        @Override public Map<String, Object> load() { return data; }
        @Override public Map<String, Object> save(Map<String, Object> d) { return d; }
    }

    @Test
    void runsFolderInOrderWithExtractionChaining() throws Exception {
        FakeHttp http = new FakeHttp();
        var runner = runner(http);
        runner.start(new RunCollectionUseCase.StartCommand("f1", null, 0, false));
        awaitDone(runner);

        var st = runner.state();
        assertFalse(st.running());
        assertEquals(3, st.total());
        assertEquals(3, st.results().size());
        assertEquals("Fluxo", st.folderName());

        // login extracted token, criar received it as bearer, sumir failed its test
        var r2 = st.results().get(1);
        assertEquals(201, r2.status());
        assertTrue(r2.tests().stream().allMatch(t -> Boolean.TRUE.equals(t.pass())));
        assertEquals(Map.of("token", "tok-1"), st.results().get(0).extracted());

        assertEquals(1, countBearer(http), "second request should carry the extracted bearer token");
        long totalTests = st.results().stream().flatMap(r -> r.tests().stream())
                .filter(ponto.tools.http.domain.DeclarativeTests.TestResult::enabled).count();
        assertEquals(4, totalTests); // 1 + 2 + 1 tests
    }

    @Test
    void stopOnFailureHaltsRun() throws Exception {
        FakeHttp http = new FakeHttp();
        Map<String, Object> col = collection();
        List<Object> items = new ArrayList<>((List<?>) col.get("items"));
        items.add(Map.of("id", "r4", "name", "nunca", "method", "GET", "url", "{{base}}/never",
                "folderId", "f1", "headers", List.of(),
                "tests", List.of(Map.of("target", "status", "op", "equals", "expected", "200"))));
        col.put("items", items);
        SendHttpRequestUseCase send = new SendHttpRequestInteractor(http, null, new FakeSecrets(), null,
                HttpModels.DEFAULT_MAX_BYTES, new JacksonJson());
        var runner = new CollectionRunnerInteractor(new MapStore(col), send, new FakeSecrets(), new JacksonJson());
        runner.start(new RunCollectionUseCase.StartCommand("f1", null, 0, true));
        awaitDone(runner);
        assertEquals(3, runner.state().results().size(), "fourth item must be skipped after the failing one");
        assertTrue(http.sent.stream().noneMatch(r -> r.url().contains("/never")));
    }

    @Test
    void cancelBeforeStartPreventsRemainingItems() throws Exception {
        FakeHttp http = new FakeHttp();
        var runner = runner(http);
        runner.start(new RunCollectionUseCase.StartCommand("f1", null, 2000, false));
        runner.cancel();
        awaitDone(runner);
        assertTrue(runner.state().results().size() <= 1);
        assertEquals("Cancelado pelo usuário.", runner.state().error());
    }

    private static long countBearer(FakeHttp http) {
        return http.sent.stream()
                .filter(r -> r.headers() != null && r.headers().stream()
                        .anyMatch(h -> "Authorization".equalsIgnoreCase(h.name()) && h.value() != null
                                && h.value().equals("Bearer tok-1")))
                .count();
    }

    private static void awaitDone(RunCollectionUseCase runner) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (runner.state().running() && System.nanoTime() < deadline) {
            Thread.sleep(20);
        }
        assertFalse(runner.state().running(), "runner should finish");
    }
}