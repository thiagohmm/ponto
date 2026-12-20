package ponto.tools.http.domain.monitor;

import ponto.tools.http.domain.HttpModels;
import ponto.tools.http.domain.JsonPath;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Classifies one raw HTTP response against a monitor config. Pure: the JSON
 * body is parsed through the injected {@link JsonParser} (keeps domain free of
 * the Jackson adapter).
 */
public final class MonitorEvaluator {

    @FunctionalInterface
    public interface JsonParser { Object parse(String text); }

    private final JsonParser json;

    public MonitorEvaluator(JsonParser json) { this.json = json; }

    public record Evaluation(MonitorDomain.Outcome outcome, String validationDetail, String error) { }

    public Evaluation evaluate(MonitorDomain.MonitorConfig cfg, HttpModels.HttpResponse res) {
        if (res == null) {
            return new Evaluation(MonitorDomain.Outcome.FAILURE, null,
                    MonitorDomain.sanitizeError("Sem resposta do executor.", List.of()));
        }
        if (res.error() != null && !res.error().isBlank()) {
            return new Evaluation(MonitorDomain.Outcome.FAILURE, null,
                    MonitorDomain.sanitizeError(res.error(), List.of()));
        }
        if (!cfg.expectedStatuses().contains(res.status())) {
            return new Evaluation(MonitorDomain.Outcome.FAILURE, null,
                    MonitorDomain.sanitizeError("Status inesperado: " + res.status()
                            + " (esperado " + cfg.expectedStatuses() + ")", List.of()));
        }
        if (cfg.validatesJson()) {
            Object parsed = json == null ? null : safeParse(res.body());
            Object actual = parsed == null ? null : JsonPath.get(parsed, cfg.jsonPath());
            if (actual == null) {
                return new Evaluation(MonitorDomain.Outcome.FAILURE, "Campo ausente: " + cfg.jsonPath(), null);
            }
            String actualStr = actual instanceof String s ? s
                    : (actual instanceof Number || actual instanceof Boolean) ? String.valueOf(actual) : null;
            if (actualStr == null || !actualStr.equals(cfg.expectedValue())) {
                return new Evaluation(MonitorDomain.Outcome.FAILURE,
                        "Esperado " + cfg.jsonPath() + "=" + cfg.expectedValue()
                                + ", recebido " + (actualStr == null ? "(não escalar)" : actualStr), null);
            }
        }
        if (res.elapsedMs() > cfg.maxResponseMs()) {
            return new Evaluation(MonitorDomain.Outcome.DEGRADED, null,
                    "Latência " + res.elapsedMs() + " ms acima do máximo de " + cfg.maxResponseMs() + " ms");
        }
        return new Evaluation(MonitorDomain.Outcome.SUCCESS, null, null);
    }

    private Object safeParse(String body) {
        if (body == null || body.isBlank()) return null;
        try { return json.parse(body); } catch (Exception e) { return null; }
    }

    /** Values that must never leak into history: sensitive header values + auth material. */
    public static List<String> secretValuesFor(Map<String, Object> item) {
        List<String> values = new ArrayList<>();
        if (item == null) return values;
        if (item.get("headers") instanceof List<?> hs) {
            for (Object h : hs) {
                if (h instanceof Map<?, ?> m) {
                    String name = String.valueOf(m.get("name") == null ? "" : m.get("name")).toLowerCase(java.util.Locale.ROOT);
                    String value = String.valueOf(m.get("value") == null ? "" : m.get("value"));
                    if (!value.isBlank() && (name.equals("authorization") || name.equals("cookie")
                            || name.contains("api-key") || name.contains("token") || name.contains("secret"))) {
                        values.add(value);
                        if (value.startsWith("Bearer ")) values.add(value.substring(7));
                        if (value.startsWith("Basic ")) values.add(value.substring(6));
                    }
                }
            }
        }
        if (item.get("auth") instanceof Map<?, ?> auth) {
            for (String k : List.of("token", "password", "secretAccessKey", "clientSecret")) {
                Object v = auth.get(k);
                if (v != null && !String.valueOf(v).isBlank()) values.add(String.valueOf(v));
            }
        }
        return values;
    }
}
