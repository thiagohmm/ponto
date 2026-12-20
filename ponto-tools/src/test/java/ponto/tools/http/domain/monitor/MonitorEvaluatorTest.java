package ponto.tools.http.domain.monitor;

import org.junit.jupiter.api.Test;
import ponto.tools.http.domain.HttpModels;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class MonitorEvaluatorTest {
    private final MonitorEvaluator evaluator = new MonitorEvaluator(text -> {
        try { return new tools.jackson.databind.json.JsonMapper().readValue(text, Object.class); }
        catch (Exception e) { return null; }
    });

    private static HttpModels.HttpResponse resp(int status, String body, long ms, String error) {
        return new HttpModels.HttpResponse(status, "OK", List.of(), body, false, "application/json", ms, error);
    }

    private static MonitorDomain.MonitorConfig cfg(Set<Integer> statuses, long maxMs, String path, String expected) {
        return new MonitorDomain.MonitorConfig("m", "n", "r1", 60, 30, statuses, maxMs, 3, path, expected, null, true);
    }

    @Test void successWhenStatusMatches() {
        assertEquals(MonitorDomain.Outcome.SUCCESS,
                evaluator.evaluate(cfg(Set.of(200), 5000, null, null), resp(200, "{}", 100, null)).outcome());
    }

    @Test void unexpectedStatusIsFailure() {
        assertEquals(MonitorDomain.Outcome.FAILURE,
                evaluator.evaluate(cfg(Set.of(200), 5000, null, null), resp(503, "", 100, null)).outcome());
    }

    @Test void slowResponseIsDegradedNotFailure() {
        assertEquals(MonitorDomain.Outcome.DEGRADED,
                evaluator.evaluate(cfg(Set.of(200), 500, null, null), resp(200, "{}", 900, null)).outcome());
    }

    @Test void timeoutErrorIsFailure() {
        var ev = evaluator.evaluate(cfg(Set.of(200), 5000, null, null),
                resp(0, null, 30000, "Read timeout after 30000 ms"));
        assertEquals(MonitorDomain.Outcome.FAILURE, ev.outcome());
    }

    @Test void jsonValidationPassAndFail() {
        assertEquals(MonitorDomain.Outcome.SUCCESS,
                evaluator.evaluate(cfg(Set.of(200), 5000, "data.status", "ok"), resp(200, "{\"data\":{\"status\":\"ok\"}}", 10, null)).outcome());
        assertEquals(MonitorDomain.Outcome.FAILURE,
                evaluator.evaluate(cfg(Set.of(200), 5000, "data.status", "ok"), resp(200, "{\"data\":{\"status\":\"down\"}}", 10, null)).outcome());
        assertEquals(MonitorDomain.Outcome.FAILURE,
                evaluator.evaluate(cfg(Set.of(200), 5000, "data.status", "ok"), resp(200, "not-json", 10, null)).outcome());
    }
}
