package ponto.tools.http.application.usecase;

import ponto.tools.http.domain.MonitorModels;
import ponto.tools.http.domain.MonitorModels.Monitor;
import ponto.tools.http.domain.MonitorModels.MonitorConfig;
import ponto.tools.http.domain.MonitorModels.MonitorIncident;
import ponto.tools.http.domain.MonitorModels.MonitorRun;
import ponto.tools.http.domain.MonitorModels.MonitorRuntime;
import ponto.tools.http.domain.MonitorModels.MonitorState;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Maps monitors to/from the raw map shape persisted in monitors.json
 * (versioned: {@code {"version":1}}). Pure application code — the storage
 * adapter stays a dumb file I/O layer. Unknown/missing fields fall back to
 * safe defaults so a hand-edited or older document never bricks the app.
 */
public final class MonitorCodec {
    private MonitorCodec() { }

    @SuppressWarnings("unchecked")
    public static Monitor fromMap(Map<String, Object> m) {
        Map<String, Object> cfg = m.get("config") instanceof Map<?, ?> c ? (Map<String, Object>) c : Map.of();
        Map<String, Object> rt = m.get("runtime") instanceof Map<?, ?> r ? (Map<String, Object>) r : Map.of();

        MonitorConfig config = new MonitorConfig(
                str(cfg.get("id")),
                str(cfg.get("name")),
                str(cfg.get("sourceItemId")),
                cfg.get("request") instanceof Map<?, ?> req ? (Map<String, Object>) req : Map.of(),
                intOr(cfg.get("intervalSeconds"), 60),
                intOr(cfg.get("timeoutSeconds"), 30),
                intOr(cfg.get("expectedStatus"), 200),
                longOr(cfg.get("maxResponseMs"), 5000L),
                intOr(cfg.get("failureThreshold"), 3),
                str(cfg.get("jsonPath")),
                str(cfg.get("jsonExpect")),
                longOr(cfg.get("createdAt"), System.currentTimeMillis()));

        MonitorRuntime runtime = new MonitorRuntime();
        runtime.state = enumOr(MonitorState.class, str(rt.get("state")), MonitorState.PENDING);
        runtime.resumeState = enumOr(MonitorState.class, str(rt.get("resumeState")), null);
        runtime.consecutiveFailures = intOr(rt.get("consecutiveFailures"), 0);
        runtime.lastRunAt = nullableLong(rt.get("lastRunAt"));
        runtime.nextRunAt = nullableLong(rt.get("nextRunAt"));
        if (rt.get("history") instanceof List<?> h) {
            for (Object o : h) {
                if (o instanceof Map<?, ?> r) {
                    Map<String, Object> rm = (Map<String, Object>) r;
                    runtime.history.add(new MonitorRun(
                            longOr(rm.get("at"), 0L),
                            rm.get("status") instanceof Number s ? s.intValue() : null,
                            longOr(rm.get("elapsedMs"), 0L),
                            Boolean.TRUE.equals(rm.get("ok")),
                            Boolean.TRUE.equals(rm.get("slow")),
                            str(rm.get("validation")),
                            str(rm.get("error"))));
                }
            }
        }
        if (rt.get("incidents") instanceof List<?> inc) {
            for (Object o : inc) {
                if (o instanceof Map<?, ?> i) {
                    Map<String, Object> im = (Map<String, Object>) i;
                    runtime.incidents.add(new MonitorIncident(
                            longOr(im.get("startedAt"), 0L),
                            nullableLong(im.get("endedAt")),
                            str(im.get("reason"))));
                }
            }
        }
        Monitor mon = new Monitor(config);
        mon.runtime = runtime;
        return mon;
    }

    public static Map<String, Object> toMap(Monitor m) {
        Map<String, Object> cfg = new LinkedHashMap<>();
        cfg.put("id", m.config.id());
        cfg.put("name", m.config.name());
        cfg.put("sourceItemId", m.config.sourceItemId());
        cfg.put("request", m.config.request());
        cfg.put("intervalSeconds", m.config.intervalSeconds());
        cfg.put("timeoutSeconds", m.config.timeoutSeconds());
        cfg.put("expectedStatus", m.config.expectedStatus());
        cfg.put("maxResponseMs", m.config.maxResponseMs());
        cfg.put("failureThreshold", m.config.failureThreshold());
        cfg.put("jsonPath", m.config.jsonPath());
        cfg.put("jsonExpect", m.config.jsonExpect());
        cfg.put("createdAt", m.config.createdAt());

        Map<String, Object> rt = new LinkedHashMap<>();
        rt.put("state", m.runtime.state.name());
        rt.put("resumeState", m.runtime.resumeState == null ? null : m.runtime.resumeState.name());
        rt.put("consecutiveFailures", m.runtime.consecutiveFailures);
        rt.put("lastRunAt", m.runtime.lastRunAt);
        rt.put("nextRunAt", m.runtime.nextRunAt);
        List<Map<String, Object>> history = new ArrayList<>();
        for (MonitorRun r : m.runtime.history) {
            Map<String, Object> rm = new LinkedHashMap<>();
            rm.put("at", r.at());
            rm.put("status", r.status());
            rm.put("elapsedMs", r.elapsedMs());
            rm.put("ok", r.ok());
            rm.put("slow", r.slow());
            rm.put("validation", r.validation());
            rm.put("error", r.error());
            history.add(rm);
        }
        rt.put("history", history);
        List<Map<String, Object>> incidents = new ArrayList<>();
        for (MonitorIncident i : m.runtime.incidents) {
            Map<String, Object> im = new LinkedHashMap<>();
            im.put("startedAt", i.startedAt());
            im.put("endedAt", i.endedAt());
            im.put("reason", i.reason());
            incidents.add(im);
        }
        rt.put("incidents", incidents);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("config", cfg);
        out.put("runtime", rt);
        return out;
    }

    /** API view of a monitor with the requested stats window. */
    public static Map<String, Object> toView(Monitor m, ponto.tools.http.domain.MonitorModels.MonitorStats stats,
                                             long now) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", m.config.id());
        out.put("name", m.config.name());
        out.put("sourceItemId", m.config.sourceItemId());
        out.put("state", m.runtime.state.name());
        out.put("paused", m.runtime.state == MonitorState.PAUSED);
        out.put("intervalSeconds", m.config.intervalSeconds());
        out.put("timeoutSeconds", m.config.timeoutSeconds());
        out.put("expectedStatus", m.config.expectedStatus());
        out.put("maxResponseMs", m.config.maxResponseMs());
        out.put("failureThreshold", m.config.failureThreshold());
        out.put("jsonPath", m.config.jsonPath());
        out.put("jsonExpect", m.config.jsonExpect());
        out.put("createdAt", m.config.createdAt());
        out.put("requestSummary", requestSummary(m.config));
        out.put("running", m.running);
        out.put("consecutiveFailures", m.runtime.consecutiveFailures);
        out.put("lastRunAt", m.runtime.lastRunAt);
        out.put("nextRunAt", m.runtime.state == MonitorState.PAUSED ? null : m.runtime.nextRunAt);
        Map<String, Object> st = new LinkedHashMap<>();
        st.put("availabilityPct", stats == null ? null : stats.availabilityPct());
        st.put("avgMs", stats == null ? null : stats.avgMs());
        st.put("p95Ms", stats == null ? null : stats.p95Ms());
        st.put("total", stats == null ? null : stats.total());
        st.put("okCount", stats == null ? null : stats.okCount());
        out.put("stats", st);
        if (m.runtime.history.isEmpty()) {
            out.put("lastRun", null);
        } else {
            out.put("lastRun", runMap(m.runtime.history.get(m.runtime.history.size() - 1)));
        }
        out.put("historyCount", m.runtime.history.size());
        out.put("now", now);
        return out;
    }

    public static Map<String, Object> runMap(MonitorRun r) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("at", r.at());
        out.put("status", r.status());
        out.put("elapsedMs", r.elapsedMs());
        out.put("ok", r.ok());
        out.put("slow", r.slow());
        out.put("validation", r.validation());
        out.put("error", r.error());
        return out;
    }

    public static Map<String, Object> incidentMap(MonitorIncident i) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("startedAt", i.startedAt());
        out.put("endedAt", i.endedAt());
        out.put("reason", i.reason());
        return out;
    }

    /** "GET https://…" from the snapshot — headers/body never leave the engine. */
    public static String requestSummary(MonitorConfig cfg) {
        String method = str(cfg.request().get("method"));
        String url = str(cfg.request().get("url"));
        String m = method == null || method.isBlank() ? "GET" : method;
        return url == null || url.isBlank() ? m : m + " " + url;
    }

    private static String str(Object o) {
        if (o == null) return null;
        String s = String.valueOf(o);
        return s.isEmpty() ? null : s;
    }

    private static int intOr(Object o, int d) {
        return o instanceof Number n ? n.intValue() : d;
    }

    private static long longOr(Object o, long d) {
        return o instanceof Number n ? n.longValue() : d;
    }

    private static Long nullableLong(Object o) {
        return o instanceof Number n ? n.longValue() : null;
    }

    private static <E extends Enum<E>> E enumOr(Class<E> type, String name, E d) {
        if (name == null) return d;
        try {
            return Enum.valueOf(type, name);
        } catch (IllegalArgumentException e) {
            return d;
        }
    }
}
