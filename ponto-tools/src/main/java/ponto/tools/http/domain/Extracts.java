package ponto.tools.http.domain;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;

/**
 * Applies response extractions (Fase 2): computes the value of each
 * {@link HttpModels.Extract} against an {@link HttpModels.HttpResponse} and
 * returns the {@code var -> value} pairs to store as environment variables.
 */
public final class Extracts {

    private Extracts() { }

    public static Map<String, String> apply(List<HttpModels.Extract> extracts, HttpModels.HttpResponse res) {
        return apply(extracts, res, null);
    }

    /** jsonParser converts a body string into maps/lists; null body parse -> null. */
    public static Map<String, String> apply(List<HttpModels.Extract> extracts, HttpModels.HttpResponse res,
                                            Function<String, Object> jsonParser) {
        Map<String, String> out = new LinkedHashMap<>();
        if (extracts == null || extracts.isEmpty() || res == null) return out;
        Object json = null;
        boolean jsonParsed = false;
        for (HttpModels.Extract e : extracts) {
            if (e == null || e.var() == null || e.var().isBlank()) continue;
            if (e.enabled() != null && !e.enabled()) continue;
            String kind = e.kind() == null || e.kind().isBlank() ? "json" : e.kind().trim().toLowerCase(Locale.ROOT);
            String value = switch (kind) {
                case "json" -> {
                    if (!jsonParsed) { json = tryParseJson(res.body(), jsonParser); jsonParsed = true; }
                    yield JsonPath.getString(json, e.path());
                }
                case "token" -> {
                    if (!jsonParsed) { json = tryParseJson(res.body(), jsonParser); jsonParsed = true; }
                    yield tokenValue(json, e.path());
                }

                case "header" -> headerValue(res, e.path() == null || e.path().isBlank() ? e.var() : e.path());
                case "cookie" -> cookieValue(res, e.path() == null || e.path().isBlank() ? e.var() : e.path());
                case "status" -> String.valueOf(res.status());
                case "body" -> res.body();
                default -> null;
            };
            if (value != null) out.put(e.var().trim(), value);
        }
        return out;
    }

    /** token: json path, falling back to the usual token field names. */
    private static String tokenValue(Object json, String path) {
        if (path != null && !path.isBlank()) {
            String v = JsonPath.getString(json, path);
            if (v != null) return v;
        }
        for (String candidate : List.of("access_token", "accessToken", "token", "id_token")) {
            String v = JsonPath.getString(json, candidate);
            if (v != null) return v;
            Object data = JsonPath.get(json, "data");
            if (data != null) {
                v = JsonPath.getString(data, candidate);
                if (v != null) return v;
            }
        }
        return null;
    }

    private static String headerValue(HttpModels.HttpResponse res, String name) {
        if (name == null || res.headers() == null) return null;
        for (HttpModels.Header h : res.headers()) {
            if (h != null && h.name() != null && h.name().equalsIgnoreCase(name.trim())) return h.value();
        }
        return null;
    }

    /** Parses Set-Cookie response headers and returns the value of {@code name}. */
    private static String cookieValue(HttpModels.HttpResponse res, String name) {
        if (name == null || res.headers() == null) return null;
        String wanted = name.trim();
        for (HttpModels.Header h : res.headers()) {
            if (h == null || h.name() == null || !h.name().equalsIgnoreCase("Set-Cookie")) continue;
            String v = h.value();
            if (v == null) continue;
            String pair = v.split(";", 2)[0].trim();
            int eq = pair.indexOf('=');
            if (eq <= 0) continue;
            if (pair.substring(0, eq).trim().equals(wanted)) return pair.substring(eq + 1).trim();
        }
        return null;
    }

    private static Object tryParseJson(String body, Function<String, Object> jsonParser) {
        if (body == null || body.isBlank() || jsonParser == null) return null;
        try {
            return jsonParser.apply(body);
        } catch (Exception e) {
            return null;
        }
    }
}