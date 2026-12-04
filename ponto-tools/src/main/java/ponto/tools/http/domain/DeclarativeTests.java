package ponto.tools.http.domain;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Function;
import java.util.regex.Pattern;

/**
 * Server-side evaluation of the declarative tests saved on collection items —
 * Java port of {@code runOneTest} from http-ui/app.js, with the same ops and
 * semantics (equals/gte/lt/in over status, contains/equals/matches/exists over
 * body, exists/equals/contains over header, exists/equals/contains over JSON path).
 */
public final class DeclarativeTests {

    /** One test as saved on an item ({@code item.tests}). */
    public record TestSpec(String id, String target, String op, String expected,
                           String header, String path, Boolean enabled) { }

    /** Outcome of a single test ({@code pass} is null when the test is disabled). */
    public record TestResult(String id, String target, String op, String expected,
                             String header, String path, boolean enabled, Boolean pass, String detail) { }

    private DeclarativeTests() { }

    public static List<TestResult> runAll(List<TestSpec> tests, HttpModels.HttpResponse res,
                                          Function<String, Object> jsonParser) {
        List<TestResult> out = new ArrayList<>();
        if (tests == null || res == null) return out;
        for (TestSpec t : tests) {
            if (t == null) continue;
            out.add(runOne(t, res, jsonParser));
        }
        return out;
    }

    public static TestResult runOne(TestSpec t, HttpModels.HttpResponse res, Function<String, Object> jsonParser) {
        boolean enabled = t.enabled() == null || t.enabled();
        if (!enabled) {
            return new TestResult(t.id(), t.target(), t.op(), t.expected(), t.header(), t.path(),
                    false, null, "desativado");
        }
        try {
            String target = t.target() == null ? "" : t.target();
            String op = t.op() == null ? "" : t.op();
            String expected = t.expected() == null ? "" : t.expected();
            switch (target) {
                case "status": return statusTest(t, res, op, expected);
                case "body": return bodyTest(t, res, op, expected);
                case "header": return headerTest(t, res, op, expected);
                case "json": return jsonTest(t, res, op, expected, jsonParser);
                default: return result(t, false, "operação desconhecida");
            }
        } catch (Exception e) {
            return result(t, false, "erro: " + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()));
        }
    }

    private static TestResult statusTest(TestSpec t, HttpModels.HttpResponse res, String op, String expected) {
        int code = res.status();
        switch (op) {
            case "equals": return result(t, code == parseInt(expected, -1), "status " + code + " " + (code == parseInt(expected, -1) ? "==" : "!=") + " " + expected);
            case "gte": return result(t, code >= parseInt(expected, 0), "status " + code + " >= " + expected);
            case "lt": return result(t, code < parseInt(expected, Integer.MAX_VALUE), "status " + code + " < " + expected);
            case "in": {
                List<Integer> set = new ArrayList<>();
                for (String part : expected.split(",")) {
                    try { set.add(Integer.parseInt(part.trim())); } catch (NumberFormatException ignored) { }
                }
                boolean has = set.contains(code);
                return result(t, has, "status " + code + " " + (has ? "∈" : "∉") + " [" + String.join(", ", set.stream().map(String::valueOf).toList()) + "]");
            }
            default: return result(t, false, "operação desconhecida");
        }
    }

    private static TestResult bodyTest(TestSpec t, HttpModels.HttpResponse res, String op, String expected) {
        String body = res.body() == null ? "" : res.body();
        switch (op) {
            case "exists": return result(t, !body.isEmpty(), "corpo com " + body.length() + " bytes");
            case "contains": return result(t, body.contains(expected),
                    "corpo " + (body.contains(expected) ? "contém" : "não contém") + " \"" + truncate(expected, 60) + "\"");
            case "equals": return result(t, body.equals(expected), "corpo == esperado");
            case "matches": {
                boolean matches = Pattern.compile(expected).matcher(body).find();
                return result(t, matches, "corpo " + (matches ? "casa" : "não casa") + " /" + truncate(expected, 60) + "/");
            }
            default: return result(t, false, "operação desconhecida");
        }
    }

    private static TestResult headerTest(TestSpec t, HttpModels.HttpResponse res, String op, String expected) {
        String name = t.header() == null ? "" : t.header();
        HttpModels.Header found = null;
        for (HttpModels.Header h : res.headers() == null ? List.<HttpModels.Header>of() : res.headers()) {
            if (h != null && h.name() != null && h.name().equalsIgnoreCase(name.trim())) { found = h; break; }
        }
        String value = found == null || found.value() == null ? "" : found.value();
        switch (op) {
            case "exists": return result(t, found != null,
                    found != null ? "header \"" + name + "\" encontrado" : "header \"" + name + "\" ausente");
            case "equals": return result(t, found != null && value.equals(expected),
                    "\"" + name + "\" = \"" + (found == null ? "(ausente)" : value) + "\"");
            case "contains": {
                boolean has = found != null && value.contains(expected);
                return result(t, has, "\"" + name + "\" " + (has ? "contém" : "não contém") + " \"" + expected + "\"");
            }
            default: return result(t, false, "operação desconhecida");
        }
    }

    private static TestResult jsonTest(TestSpec t, HttpModels.HttpResponse res, String op, String expected,
                                       Function<String, Object> jsonParser) {
        Object json = null;
        try {
            json = res.body() == null ? null : (jsonParser == null ? null : jsonParser.apply(res.body()));
        } catch (Exception e) {
            return result(t, false, "corpo não é JSON válido");
        }
        if (json == null && res.body() != null && !res.body().isBlank()) {
            return result(t, false, "corpo não é JSON válido");
        }
        String path = t.path() == null || t.path().isBlank() ? "$" : t.path();
        Object value = JsonPath.get(json, path);
        switch (op) {
            case "exists": return result(t, value != null, "path " + path + " " + (value != null ? "existe" : "não existe"));
            case "equals": {
                boolean eq = String.valueOf(value).equals(expected);
                return result(t, eq, path + " == " + expected + " (" + value + ")");
            }
            case "contains": {
                String s = value instanceof String str ? str : String.valueOf(value);
                boolean has = s != null && s.contains(expected);
                return result(t, has, path + " " + (has ? "contém" : "não contém") + " \"" + truncate(expected, 60) + "\"");
            }
            default: return result(t, false, "operação desconhecida");
        }
    }

    private static TestResult result(TestSpec t, boolean pass, String detail) {
        return new TestResult(t.id(), t.target(), t.op(), t.expected(), t.header(), t.path(), true, pass, detail);
    }

    private static int parseInt(String s, int fallback) {
        try {
            return Integer.parseInt(s.trim());
        } catch (Exception e) {
            return fallback;
        }
    }

    private static String truncate(String s, int max) {
        if (s == null) return "";
        return s.length() <= max ? s : s.substring(0, max);
    }

    /** Long summary used by the runner UI: "X de Y passaram". */
    public static String summarize(List<TestResult> results) {
        long total = results.stream().filter(r -> r.enabled()).count();
        long passed = results.stream().filter(r -> r.enabled() && Boolean.TRUE.equals(r.pass())).count();
        return passed + " de " + total + " passaram";
    }

}