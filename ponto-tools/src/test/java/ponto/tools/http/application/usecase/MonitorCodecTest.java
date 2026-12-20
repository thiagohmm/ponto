package ponto.tools.http.application.usecase;

import org.junit.jupiter.api.Test;
import ponto.tools.http.domain.MonitorModels;
import ponto.tools.http.domain.MonitorModels.Monitor;
import ponto.tools.http.domain.MonitorModels.MonitorConfig;
import ponto.tools.http.domain.MonitorModels.MonitorIncident;
import ponto.tools.http.domain.MonitorModels.MonitorRun;
import ponto.tools.http.domain.MonitorModels.MonitorState;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** Codec round-trips and safe defaults for hand-edited/older documents. */
class MonitorCodecTest {

    private static MonitorConfig config() {
        return new MonitorConfig("mon_1", "API principal", "it42",
                new LinkedHashMap<>(Map.of("method", "GET", "url", "http://fake/health")),
                30, 10, 204, 1500L, 5, "status", "ok", 1000L);
    }

    private static Monitor rich() {
        Monitor m = new Monitor(config());
        m.runtime.state = MonitorState.DOWN;
        m.runtime.resumeState = MonitorState.HEALTHY;
        m.runtime.consecutiveFailures = 7;
        m.runtime.lastRunAt = 2000L;
        m.runtime.nextRunAt = 3200L;
        m.runtime.history.add(new MonitorRun(1500L, 200, 40L, true, false, "pass", null));
        m.runtime.history.add(new MonitorRun(2000L, 503, 12L, false, false, "skip", "HTTP 503"));
        m.runtime.incidents.add(new MonitorIncident(2000L, null, "HTTP 503"));
        return m;
    }

    @Test
    void mapRoundTripPreservesEverything() {
        Monitor original = rich();
        Map<String, Object> map = MonitorCodec.toMap(original);
        Monitor back = MonitorCodec.fromMap(map);
        assertEquals(original.config, back.config);
        assertEquals(original.runtime.state, back.runtime.state);
        assertEquals(original.runtime.resumeState, back.runtime.resumeState);
        assertEquals(original.runtime.consecutiveFailures, back.runtime.consecutiveFailures);
        assertEquals(original.runtime.lastRunAt, back.runtime.lastRunAt);
        assertEquals(original.runtime.nextRunAt, back.runtime.nextRunAt);
        assertEquals(original.runtime.history, back.runtime.history);
        assertEquals(original.runtime.incidents, back.runtime.incidents);
    }

    @Test
    void jacksonRoundTripMatchesFileStorageShape() {
        // the real store serializes the map with Jackson; make sure that survives
        tools.jackson.databind.json.JsonMapper mapper = new tools.jackson.databind.json.JsonMapper();
        Map<String, Object> map = MonitorCodec.toMap(rich());
        String json = mapper.writeValueAsString(map);
        @SuppressWarnings("unchecked")
        Map<String, Object> back = mapper.readValue(json, Map.class);
        Monitor m = MonitorCodec.fromMap(back);
        assertEquals(MonitorState.DOWN, m.runtime.state);
        assertEquals(2, m.runtime.history.size());
        assertEquals(503, m.runtime.history.get(1).status());
        assertEquals("HTTP 503", m.runtime.history.get(1).error());
        assertEquals(1, m.runtime.incidents.size());
        assertNull(m.runtime.incidents.get(0).endedAt());
    }

    @Test
    void fromMapWithGarbageFallsBackToDefaults() {
        Monitor m = MonitorCodec.fromMap(Map.of());
        assertEquals(MonitorState.PENDING, m.runtime.state);
        assertEquals(60, m.config.intervalSeconds());
        assertEquals(30, m.config.timeoutSeconds());
        assertEquals(200, m.config.expectedStatus());
        assertEquals(5000L, m.config.maxResponseMs());
        assertEquals(3, m.config.failureThreshold());
        assertTrue(m.runtime.history.isEmpty());
        assertNull(m.runtime.lastRunAt);
        assertNull(m.runtime.nextRunAt);

        // wrong types everywhere must not throw
        Map<String, Object> wrong = new LinkedHashMap<>();
        wrong.put("config", "not a map");
        wrong.put("runtime", List.of(1, 2, 3));
        Monitor m2 = MonitorCodec.fromMap(wrong);
        assertEquals(MonitorState.PENDING, m2.runtime.state);
    }

    @Test
    void unknownStateEnumFallsBackToPending() {
        Map<String, Object> cfg = new LinkedHashMap<>();
        cfg.put("id", "x");
        Map<String, Object> rt = new LinkedHashMap<>();
        rt.put("state", "SUPER_ESTADO_DO_FUTURO");
        Map<String, Object> doc = new LinkedHashMap<>();
        doc.put("config", cfg);
        doc.put("runtime", rt);
        assertEquals(MonitorState.PENDING, MonitorCodec.fromMap(doc).runtime.state);
    }

    @Test
    void requestSummaryOnlyExposesMethodAndUrl() {
        assertEquals("GET http://fake/health", MonitorCodec.requestSummary(config()));
        MonitorConfig noMethod = new MonitorConfig("i", "n", null,
                Map.of("url", "http://x"), 60, 30, 200, 5000L, 3, null, null, 0L);
        assertEquals("GET http://x", MonitorCodec.requestSummary(noMethod));
        MonitorConfig noUrl = new MonitorConfig("i", "n", null,
                Map.of("method", "POST"), 60, 30, 200, 5000L, 3, null, null, 0L);
        assertEquals("POST", MonitorCodec.requestSummary(noUrl));
        // headers and bodies must never leak into the summary
        MonitorConfig withSecrets = new MonitorConfig("i", "n", null,
                Map.of("method", "POST", "url", "http://x",
                        "headers", List.of(Map.of("name", "Authorization", "value", "Bearer ***")),
                        "body", "{\"token\":\"***\"}"),
                60, 30, 200, 5000L, 3, null, null, 0L);
        String summary = MonitorCodec.requestSummary(withSecrets);
        assertEquals("POST http://x", summary);
        assertFalse(summary.contains("Bearer"));
        assertFalse(summary.contains("token"));
    }

    @Test
    void toViewShape() {
        Monitor m = rich();
        Map<String, Object> view = MonitorCodec.toView(m, MonitorModels.MonitorStats.EMPTY, 9999L);
        assertEquals("mon_1", view.get("id"));
        assertEquals("DOWN", view.get("state"));
        assertFalse((Boolean) view.get("paused"));
        assertEquals("GET http://fake/health", view.get("requestSummary"));
        assertEquals(2, view.get("historyCount"));
        @SuppressWarnings("unchecked")
        Map<String, Object> lastRun = (Map<String, Object>) view.get("lastRun");
        assertEquals(503, lastRun.get("status"));
        assertEquals(9999L, view.get("now"));
        @SuppressWarnings("unchecked")
        Map<String, Object> stats = (Map<String, Object>) view.get("stats");
        assertEquals(0, stats.get("total"));
        assertNull(stats.get("availabilityPct"));

        // paused monitors hide nextRunAt
        m.runtime.state = MonitorState.PAUSED;
        Map<String, Object> pausedView = MonitorCodec.toView(m, null, 1L);
        assertNull(pausedView.get("nextRunAt"));
        assertTrue((Boolean) pausedView.get("paused"));

        // empty history → lastRun null
        Monitor fresh = new Monitor(config());
        Map<String, Object> freshView = MonitorCodec.toView(fresh, MonitorModels.MonitorStats.EMPTY, 1L);
        assertNull(freshView.get("lastRun"));
        assertEquals(0, freshView.get("historyCount"));
    }

    @Test
    void runAndIncidentMaps() {
        Map<String, Object> rm = MonitorCodec.runMap(new MonitorRun(5L, 200, 7L, true, false, "skip", null));
        assertEquals(5L, rm.get("at"));
        assertEquals(200, rm.get("status"));
        assertEquals(true, rm.get("ok"));
        Map<String, Object> im = MonitorCodec.incidentMap(new MonitorIncident(1L, 2L, "down"));
        assertEquals(1L, im.get("startedAt"));
        assertEquals(2L, im.get("endedAt"));
        assertEquals("down", im.get("reason"));
    }

    @Test
    void historyIsMutableListAfterRoundTrip() {
        Monitor m = rich();
        Monitor back = MonitorCodec.fromMap(MonitorCodec.toMap(m));
        assertInstanceOf(ArrayList.class, back.runtime.history);
        back.runtime.history.add(new MonitorRun(3000L, 200, 1L, true, false, "skip", null));
        assertEquals(3, back.runtime.history.size());
        assertEquals(2, m.runtime.history.size(), "original must not be touched");
    }

    @Test
    void emptyHistoryRoundTrip() {
        Monitor m = new Monitor(config());
        Monitor back = MonitorCodec.fromMap(MonitorCodec.toMap(m));
        assertTrue(back.runtime.history.isEmpty());
        assertTrue(back.runtime.incidents.isEmpty());
        assertEquals(MonitorState.PENDING, back.runtime.state);
    }

    @Test
    void listRoundTripViaJacksonLikeTheStore() {
        tools.jackson.databind.json.JsonMapper mapper = new tools.jackson.databind.json.JsonMapper();
        List<Map<String, Object>> docs = new ArrayList<>();
        docs.add(MonitorCodec.toMap(rich()));
        String json = mapper.writeValueAsString(Map.of("version", 1, "monitors", docs));
        @SuppressWarnings("unchecked")
        Map<String, Object> doc = mapper.readValue(json, Map.class);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> list = (List<Map<String, Object>>) doc.get("monitors");
        assertEquals(1, list.size());
        Monitor m = MonitorCodec.fromMap(list.get(0));
        assertEquals("API principal", m.config.name());
    }
}
