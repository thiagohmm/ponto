package ponto.tools.http.domain;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.*;

class DeclarativeTestsTest {

    private static final Function<String, Object> PARSER = text -> {
        try { return new tools.jackson.databind.json.JsonMapper().readValue(text, Object.class); }
        catch (Exception e) { return null; }
    };

    private static HttpModels.HttpResponse res(int status, String body, HttpModels.Header... headers) {
        return new HttpModels.HttpResponse(status, "OK", List.of(headers), body, false,
                "application/json", 1, null, false, 0, body == null ? 0 : body.length());
    }

    @Test
    void statusOps() {
        var r = res(201, "");
        assertTrue(DeclarativeTests.runOne(new DeclarativeTests.TestSpec(null, "status", "equals", "201", null, null, null), r, PARSER).pass());
        assertTrue(DeclarativeTests.runOne(new DeclarativeTests.TestSpec(null, "status", "gte", "200", null, null, null), r, PARSER).pass());
        assertFalse(DeclarativeTests.runOne(new DeclarativeTests.TestSpec(null, "status", "lt", "200", null, null, null), r, PARSER).pass());
        assertTrue(DeclarativeTests.runOne(new DeclarativeTests.TestSpec(null, "status", "in", "200, 201", null, null, null), r, PARSER).pass());
    }

    @Test
    void bodyOps() {
        var r = res(200, "{\"ok\":true}");
        assertTrue(DeclarativeTests.runOne(new DeclarativeTests.TestSpec(null, "body", "contains", "\"ok\"", null, null, null), r, PARSER).pass());
        assertTrue(DeclarativeTests.runOne(new DeclarativeTests.TestSpec(null, "body", "matches", "\\{.*}", null, null, null), r, PARSER).pass());
        assertFalse(DeclarativeTests.runOne(new DeclarativeTests.TestSpec(null, "body", "equals", "other", null, null, null), r, PARSER).pass());
    }

    @Test
    void headerOps() {
        var r = res(200, "", new HttpModels.Header("Content-Type", "application/json"));
        assertTrue(DeclarativeTests.runOne(new DeclarativeTests.TestSpec(null, "header", "exists", "", "content-type", null, null), r, PARSER).pass());
        assertTrue(DeclarativeTests.runOne(new DeclarativeTests.TestSpec(null, "header", "contains", "json", "Content-Type", null, null), r, PARSER).pass());
        assertFalse(DeclarativeTests.runOne(new DeclarativeTests.TestSpec(null, "header", "equals", "text/html", "content-type", null, null), r, PARSER).pass());
    }

    @Test
    void jsonOps() {
        var r = res(200, "{\"data\":{\"users\":[{\"id\":7}]}}");
        assertTrue(DeclarativeTests.runOne(new DeclarativeTests.TestSpec(null, "json", "exists", "", null, "data.users[0].id", null), r, PARSER).pass());
        assertTrue(DeclarativeTests.runOne(new DeclarativeTests.TestSpec(null, "json", "equals", "7", null, "data.users.0.id", null), r, PARSER).pass());
        assertFalse(DeclarativeTests.runOne(new DeclarativeTests.TestSpec(null, "json", "exists", "", null, "data.missing", null), r, PARSER).pass());
    }

    @Test
    void disabledTestsReportNullPass() {
        var r = res(200, "");
        var out = DeclarativeTests.runOne(new DeclarativeTests.TestSpec(null, "status", "equals", "200", null, null, false), r, PARSER);
        assertFalse(out.enabled());
        assertNull(out.pass());
    }

    @Test
    void invalidJsonFailsGracefully() {
        var r = res(200, "plain text");
        var out = DeclarativeTests.runOne(new DeclarativeTests.TestSpec(null, "json", "exists", "", null, "a", null), r, PARSER);
        assertFalse(out.pass());
    }
}