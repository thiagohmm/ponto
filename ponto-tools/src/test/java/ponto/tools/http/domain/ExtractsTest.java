package ponto.tools.http.domain;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class ExtractsTest {

    private static final java.util.function.Function<String, Object> PARSER = text -> {
        try { return new tools.jackson.databind.json.JsonMapper().readValue(text, Object.class); }
        catch (Exception e) { return null; }
    };

    private static java.util.Map<String, String> apply(java.util.List<HttpModels.Extract> extracts, HttpModels.HttpResponse res) {
        return Extracts.apply(extracts, res, PARSER);
    }

    private static HttpModels.HttpResponse response(int status, String body, HttpModels.Header... headers) {
        return new HttpModels.HttpResponse(status, "OK", List.of(headers), body, false,
                "application/json", 10, null, false, 0, body == null ? 0 : body.length());
    }

    @Test
    void jsonPathNavigatesNestedObjectsAndArrays() {
        Map<String, Object> root = Map.of(
                "data", Map.of("users", List.of(Map.of("id", 7, "name", "ana"))));
        assertEquals(7, JsonPath.get(root, "data.users.0.id"));
        assertEquals(7, JsonPath.get(root, "data.users[0].id"));
        assertEquals("ana", JsonPath.getString(root, "data.users[0].name"));
        assertNull(JsonPath.get(root, "data.missing.x"));
        assertSame(root, JsonPath.get(root, "$"));
    }

    @Test
    void extractsTokenFromLoginJson() {
        var res = response(200, "{\"access_token\":\"abc123\",\"expires_in\":3600}");
        var extracted = apply(List.of(new HttpModels.Extract("token", "token", null)), res);
        assertEquals(Map.of("token", "abc123"), extracted);
    }

    @Test
    void extractsJsonPathValue() {
        var res = response(201, "{\"id\":\"u-42\",\"user\":{\"email\":\"a@b.c\"}}");
        var extracted = apply(List.of(
                new HttpModels.Extract("id", "json", "id"),
                new HttpModels.Extract("email", "json", "user.email")), res);
        assertEquals("u-42", extracted.get("id"));
        assertEquals("a@b.c", extracted.get("email"));
    }

    @Test
    void extractsHeaderCaseInsensitive() {
        var res = response(200, "{}", new HttpModels.Header("X-Request-Id", "req-1"));
        var extracted = apply(List.of(new HttpModels.Extract("reqId", "header", "x-request-id")), res);
        assertEquals("req-1", extracted.get("reqId"));
    }

    @Test
    void extractsCookieFromSetCookie() {
        var res = response(200, "{}",
                new HttpModels.Header("Set-Cookie", "session=xyz; Path=/; HttpOnly"),
                new HttpModels.Header("Set-Cookie", "other=1"));
        var extracted = apply(List.of(new HttpModels.Extract("sess", "cookie", "session")), res);
        assertEquals("xyz", extracted.get("sess"));
    }

    @Test
    void extractsStatusAndBody() {
        var res = response(404, "not found text");
        var extracted = apply(List.of(
                new HttpModels.Extract("code", "status", null),
                new HttpModels.Extract("raw", "body", null)), res);
        assertEquals("404", extracted.get("code"));
        assertEquals("not found text", extracted.get("raw"));
    }

    @Test
    void missingValuesAreSkipped() {
        var res = response(200, "{\"a\":1}");
        var extracted = apply(List.of(new HttpModels.Extract("x", "json", "nope"),
                new HttpModels.Extract("y", "header", "Missing")), res);
        assertTrue(extracted.isEmpty());
    }

    @Test
    void disabledExtractsAreIgnored() {
        var res = response(200, "{\"access_token\":\"abc\"}");
        var extracted = apply(List.of(
                new HttpModels.Extract("token", "token", null, false)), res);
        assertTrue(extracted.isEmpty());
    }
}