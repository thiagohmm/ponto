package ponto.tools.http.application.usecase;

import ponto.tools.http.application.port.in.ManageKeychainSecretUseCase;
import ponto.tools.http.application.port.in.SendHttpRequestUseCase;
import ponto.tools.http.application.port.out.HttpClientPort;
import ponto.tools.http.application.port.out.OAuth2Port;
import ponto.tools.http.domain.HttpModels;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class SendHttpRequestAwsSigV4Test {

    static final class CapturingHttp implements HttpClientPort {
        HttpModels.HttpRequest last;

        @Override
        public HttpModels.HttpResponse send(HttpModels.HttpRequest req) {
            last = req;
            return new HttpModels.HttpResponse(200, "OK", List.of(), "{}", false,
                    "application/json", 5, null, false, 0, 2);
        }

        @Override
        public boolean cancel(String requestId) { return false; }
    }

    static final class NoSecrets implements ManageKeychainSecretUseCase {
        @Override public boolean available() { return true; }
        @Override public void put(String key, String value) { }
        @Override public void delete(String key) { }
        @Override public String resolveSecrets(String text, List<String> keys) { return text; }
    }

    static final class NoOAuth implements OAuth2Port {
        @Override public String start(Map<String, Object> config) { return ""; }
        @Override public void rememberConnection(String connectionId, String tokenUrl, String clientId, String clientSecret) { }
        @Override public Map<String, Object> callback(String code, String state) { return Map.of(); }
        @Override public boolean connected(String connectionId) { return false; }
        @Override public String accessToken(String connectionId) { return null; }
        @Override public String refresh(String connectionId) { return null; }
        @Override public void disconnect(String connectionId) { }
        @Override public Map<String, Object> jwtHeader(String jwt) { return Map.of(); }
        @Override public Map<String, Object> jwtPayload(String jwt) { return Map.of(); }
        @Override public boolean jwtUsable(String jwt) { return false; }
    }

    private static SendHttpRequestInteractor interactor(CapturingHttp http) {
        return new SendHttpRequestInteractor(http, new NoOAuth(), new NoSecrets(), null, 1 << 20);
    }

    @Test
    void awsConfigAddsSigV4Headers() {
        CapturingHttp http = new CapturingHttp();
        var cmd = new SendHttpRequestUseCase.SendCommand(
                "POST", "https://api.example.com/items", List.of(), "{\"a\":1}", true, 10,
                1 << 20, false, List.of(), null, "req-1", null, null, null,
                new HttpModels.HttpExecutorAws("AKID", "SECRET", null, "us-east-1", "execute-api"),
                null);
        interactor(http).execute(cmd);
        List<HttpModels.Header> hs = http.last.headers();
        String auth = header(hs, "Authorization");
        assertNotNull(auth);
        assertTrue(auth.startsWith("AWS4-HMAC-SHA256 Credential=AKID/"), auth);
        assertTrue(auth.contains("/us-east-1/execute-api/aws4_request"));
        assertTrue(auth.contains("Signature="));
        assertNotNull(header(hs, "X-Amz-Date"));
        assertNotNull(header(hs, "X-Amz-Content-SHA256"));
        assertNull(header(hs, "X-Amz-Security-Token"));
    }

    @Test
    void sessionTokenHeaderAddedWhenPresent() {
        CapturingHttp http = new CapturingHttp();
        var cmd = new SendHttpRequestUseCase.SendCommand(
                "GET", "https://api.example.com/items", List.of(), null, true, 10,
                1 << 20, false, List.of(), null, "req-2", null, null, null,
                new HttpModels.HttpExecutorAws("AKID", "SECRET", "SESSION-TOK", "sa-east-1", "s3"),
                null);
        interactor(http).execute(cmd);
        assertEquals("SESSION-TOK", header(http.last.headers(), "X-Amz-Security-Token"));
    }

    @Test
    void noAwsConfigMeansNoSigV4Headers() {
        CapturingHttp http = new CapturingHttp();
        var cmd = new SendHttpRequestUseCase.SendCommand(
                "GET", "https://api.example.com/items", List.of(new HttpModels.Header("X-Keep", "1")),
                null, true, 10, 1 << 20, false, List.of(), null, "req-3", null, null, null, null, null);
        interactor(http).execute(cmd);
        assertNull(header(http.last.headers(), "Authorization"));
        assertEquals("1", header(http.last.headers(), "X-Keep"));
    }

    @Test
    void cookieJarIdIsForwarded() {
        CapturingHttp http = new CapturingHttp();
        var cmd = new SendHttpRequestUseCase.SendCommand(
                "GET", "https://api.example.com/items", List.of(), null, true, 10,
                1 << 20, false, List.of(), null, "req-4", null, null, null, null, "env:dev");
        interactor(http).execute(cmd);
        assertEquals("env:dev", http.last.cookieJarId());
    }

    private static String header(List<HttpModels.Header> hs, String name) {
        for (HttpModels.Header h : hs) {
            if (h != null && h.name() != null && h.name().equalsIgnoreCase(name)) return h.value();
        }
        return null;
    }
}