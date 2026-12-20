package ponto.tools.http.application.usecase.monitoring;

import ponto.tools.http.application.port.in.SendHttpRequestUseCase;
import ponto.tools.http.application.port.out.CollectionStorePort;
import ponto.tools.http.application.port.out.JsonPort;
import ponto.tools.http.domain.MonitorModels;
import ponto.tools.http.domain.HttpModels;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Builds and sends a monitor's request by reusing the same path as the
 * collection runner: collection variables + environment variables + item
 * variables, secret resolution through the keychain, auth (bearer/basic/apikey/
 * aws4), TLS/proxy, then {@link SendHttpRequestUseCase}.
 *
 * Mirrors the essential parts of {@code CollectionRunnerInteractor.runItem}
 * (tests and response extractions are intentionally not part of a monitor).
 */
public final class MonitorRequestRunner {

    private static final Pattern VAR_RE = Pattern.compile("\\{\\{\\s*([\\w.\\-]+)\\s*}}");

    private final CollectionStorePort collectionStore;
    private final SendHttpRequestUseCase send;
    private final JsonPort json;

    public MonitorRequestRunner(CollectionStorePort collectionStore,
                                SendHttpRequestUseCase send,
                                JsonPort json) {
        this.collectionStore = collectionStore;
        this.send = send;
        this.json = json;
    }

    /** True when the collection currently contains the given item. */
    public boolean itemExists(String itemId) {
        if (itemId == null || itemId.isBlank()) return false;
        try {
            Map<String, Object> collection = collectionStore.load();
            for (Map<String, Object> it : asMaps(collection.get("items"))) {
                if (itemId.equals(str(it.get("id")))) return true;
            }
            return false;
        } catch (Exception e) {
            return false;
        }
    }

    /** Result of a single monitor execution, before it is recorded. */
    public record MonitorExecution(
            int status,
            long elapsedMs,
            String error,
            Boolean validationOk,
            String validationDetail,
            Object responseBody
    ) {
        public boolean ok(MonitorModels.MonitorConfig monitor) {
            if (error != null && !error.isBlank()) return false;
            if (status != monitor.expectedStatus()) return false;
            if (monitor.maxResponseMs() > 0 && elapsedMs > monitor.maxResponseMs()) return false;
            if (monitor.validationEnabled() && Boolean.FALSE.equals(validationOk)) return false;
            return true;
        }
    }

    @SuppressWarnings("unchecked")
    public MonitorExecution run(MonitorModels.MonitorConfig monitor) {
        try {
            Map<String, Object> collection = collectionStore.load();
            List<Map<String, Object>> items = asMaps(collection.get("items"));
            Map<String, Object> item = null;
            for (Map<String, Object> it : items) {
                if (monitor.itemId() != null && monitor.itemId().equals(str(it.get("id")))) { item = it; break; }
            }
            if (item == null) {
                return new MonitorExecution(0, 0, "Requisição não encontrada na collection.", null, null, null);
            }

            // base variables: collection < environment < item
            Map<String, String> vars = new LinkedHashMap<>();
            asStrings(collection.get("collectionVariables")).forEach(vars::put);
            List<Map<String, Object>> envs = asMaps(collection.get("environments"));
            String envId = monitor.environmentId() != null && !monitor.environmentId().isBlank()
                    ? monitor.environmentId()
                    : str(collection.get("activeEnvironmentId"));
            for (Map<String, Object> e : envs) {
                if (envId != null && envId.equals(str(e.get("id")))) {
                    asStrings(e.get("variables")).forEach(vars::put);
                    break;
                }
            }
            Map<String, String> itemVars = new LinkedHashMap<>(vars);
            asStrings(item.get("vars")).forEach(itemVars::put);

            List<String> secretKeys = new ArrayList<>();
            for (Object k : list(item.get("secretVars"))) secretKeys.add(String.valueOf(k));

            String method = str(item.get("method"));
            if (method == null || method.isBlank()) method = "GET";
            String url = interpolate(str(item.get("url")), itemVars);
            List<HttpModels.Header> headers = new ArrayList<>();
            for (Map<String, Object> h : asMaps(item.get("headers"))) {
                Boolean enabled = h.get("enabled") == null ? Boolean.TRUE : asBool(h.get("enabled"));
                if (enabled == null || !enabled) continue;
                String hn = interpolate(str(h.get("name")), itemVars);
                if (hn == null || hn.isBlank()) continue;
                headers.add(new HttpModels.Header(hn, interpolate(str(h.get("value")), itemVars)));
            }
            String body = interpolate(bodyForSend(item, itemVars), itemVars);
            applyAuth(item, itemVars, headers);

            boolean followRedirects = item.get("followRedirects") == null || asBool(item.get("followRedirects"));
            long maxBytes = item.get("maxBytes") instanceof Number n ? n.longValue() : 0;

            String oauthConnectionId = item.get("auth") instanceof Map<?, ?> auth
                    && "oauth2".equalsIgnoreCase(String.valueOf(auth.get("type"))) && monitor.itemId() != null
                    ? "req_" + monitor.itemId().replaceFirst("[^A-Za-z0-9_-]", "_") : null;

            HttpModels.HttpExecutorTls tls = null;
            HttpModels.HttpExecutorProxy proxy = null;
            if (item.get("ssl") instanceof Map<?, ?> sslObj) {
                Map<String, Object> ssl = (Map<String, Object>) sslObj;
                String ts = str(ssl.get("trustStorePath"));
                String ks = str(ssl.get("keyStorePath"));
                boolean allowAll = Boolean.TRUE.equals(ssl.get("allowAllCertificates"));
                if (notBlank(ts) || notBlank(ks) || allowAll) {
                    tls = new HttpModels.HttpExecutorTls(ts, str(ssl.get("trustStorePassword")),
                            ks, str(ssl.get("keyStorePassword")), allowAll);
                }
                Object pr = ssl.get("proxy");
                if (pr instanceof Map<?, ?> prObj) {
                    Map<String, Object> pm = (Map<String, Object>) prObj;
                    String host = str(pm.get("host"));
                    if (notBlank(host)) {
                        proxy = new HttpModels.HttpExecutorProxy(host,
                                pm.get("port") instanceof Number n ? n.intValue() : 0,
                                str(pm.get("username")), str(pm.get("password")));
                    }
                }
            }

            HttpModels.HttpExecutorAws aws = null;
            if (item.get("auth") instanceof Map<?, ?> authObj2) {
                Map<String, Object> auth2 = (Map<String, Object>) authObj2;
                if ("aws4".equalsIgnoreCase(String.valueOf(auth2.getOrDefault("type", "")))) {
                    String akid = interpolate(str(auth2.get("accessKeyId")), itemVars);
                    String secret = interpolate(str(auth2.get("secretAccessKey")), itemVars);
                    if (notBlank(akid) && notBlank(secret)) {
                        aws = new HttpModels.HttpExecutorAws(akid, secret, str(auth2.get("sessionToken")),
                                str(auth2.get("region")), str(auth2.get("service")));
                    }
                }
            }

            // The monitor's own timeout overrides the item's.
            int timeoutSeconds = monitor.timeoutSeconds() > 0 ? monitor.timeoutSeconds()
                    : (item.get("timeoutSeconds") instanceof Number n ? n.intValue() : 30);

            String requestId = "monitor_" + monitor.id();
            SendHttpRequestUseCase.SendResult sr = send.execute(new SendHttpRequestUseCase.SendCommand(
                    method.toUpperCase(Locale.ROOT), url, headers, body, followRedirects,
                    timeoutSeconds, maxBytes, false, secretKeys, oauthConnectionId, requestId, null, tls, proxy, aws, null));

            HttpModels.HttpResponse res = sr.response();
            Object parsedBody = parseJsonBody(res.body());
            Boolean validationOk = null;
            String validationDetail = null;
            if (monitor.validationEnabled() && notBlank(monitor.jsonPath()) && parsedBody != null) {
                validationDetail = validateJson(parsedBody, monitor.jsonPath(), monitor.jsonEquals());
                validationOk = validationDetail == null;
            } else if (monitor.validationEnabled() && notBlank(monitor.jsonPath()) && parsedBody == null) {
                validationOk = Boolean.FALSE;
                validationDetail = "Resposta não é JSON válido.";
            }

            return new MonitorExecution(
                    res.status(),
                    res.elapsedMs(),
                    res.error(),
                    validationOk,
                    validationDetail,
                    parsedBody
            );
        } catch (Exception e) {
            String msg = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            return new MonitorExecution(0, 0, msg, null, null, null);
        }
    }

    /** Validates the JSON path; returns null on success, or a sanitized detail on failure. */
    static String validateJson(Object body, String jsonPath, String jsonEquals) {
        Object value = ponto.tools.http.domain.JsonPath.get(body, jsonPath);
        if (value == null) return "Caminho '" + jsonPath + "' ausente na resposta.";
        if (jsonEquals == null || jsonEquals.isBlank()) return null; // presence check
        String actual = String.valueOf(value);
        String expected = jsonEquals.trim();
        if (actual.trim().equals(expected)) return null;
        return "Valor '" + truncate(actual, 120) + "' != esperado '" + truncate(expected, 120) + "'.";
    }

    private Object parseJsonBody(String body) {
        return JsonPort.safeParse(json, body);
    }

    @SuppressWarnings("unchecked")
    private static void applyAuth(Map<String, Object> item, Map<String, String> vars, List<HttpModels.Header> headers) {
        if (!(item.get("auth") instanceof Map<?, ?> authObj)) return;
        Map<String, Object> auth = (Map<String, Object>) authObj;
        String type = String.valueOf(auth.getOrDefault("type", "none")).toLowerCase(Locale.ROOT);
        switch (type) {
            case "bearer" -> {
                String token = interpolate(str(auth.get("token")), vars);
                if (token != null && !token.isBlank()) {
                    setHeader(headers, "Authorization", "Bearer " + token);
                }
            }
            case "basic" -> {
                String user = interpolate(str(auth.get("username")), vars);
                String pass = interpolate(str(auth.get("password")), vars);
                String creds = (user == null ? "" : user) + ":" + (pass == null ? "" : pass);
                setHeader(headers, "Authorization", "Basic " + Base64.getEncoder().encodeToString(creds.getBytes(StandardCharsets.UTF_8)));
            }
            case "apikey" -> {
                String in = String.valueOf(auth.getOrDefault("in", "header"));
                if ("query".equalsIgnoreCase(in)) return;
                String key = interpolate(str(auth.get("key")), vars);
                String value = interpolate(str(auth.get("value")), vars);
                if (key != null && !key.isBlank()) {
                    setHeader(headers, key, value == null ? "" : value);
                }
            }
            default -> { }
        }
    }

    private static void setHeader(List<HttpModels.Header> headers, String name, String value) {
        headers.removeIf(h -> h.name() != null && h.name().equalsIgnoreCase(name));
        headers.add(new HttpModels.Header(name, value));
    }

    private static String bodyForSend(Map<String, Object> item, Map<String, String> vars) {
        String mode = str(item.get("bodyMode"));
        if (mode == null) mode = "";
        if ("none".equals(mode)) return "";
        if ("formUrlEncoded".equals(mode) || "multipartForm".equals(mode)) {
            List<Map<String, Object>> params = asMaps(item.get("formParams"));
            StringBuilder sb = new StringBuilder();
            for (Map<String, Object> p : params) {
                Boolean enabled = p.get("enabled") == null ? Boolean.TRUE : asBool(p.get("enabled"));
                if (enabled != null && !enabled) continue;
                String pn = interpolate(str(p.get("name")), vars);
                if (pn == null || pn.isBlank()) continue;
                if (sb.length() > 0) sb.append("&");
                sb.append(pn).append("=").append(encode(interpolate(str(p.get("value")), vars)));
            }
            return sb.toString();
        }
        return interpolate(str(item.get("body")), vars);
    }

    private static String encode(String s) {
        if (s == null) return "";
        return java.net.URLEncoder.encode(s, StandardCharsets.UTF_8);
    }

    static String interpolate(String text, Map<String, String> vars) {
        if (text == null || text.isEmpty()) return text == null ? "" : text;
        Matcher m = VAR_RE.matcher(text);
        StringBuilder sb = new StringBuilder();
        while (m.find()) {
            String name = m.group(1);
            String value = vars.get(name);
            String replacement = value != null ? value : m.group();
            m.appendReplacement(sb, Matcher.quoteReplacement(replacement));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    private static String truncate(String s, int max) {
        if (s == null) return "";
        return s.length() > max ? s.substring(0, max) + "…" : s;
    }

    private static boolean notBlank(String s) { return s != null && !s.isBlank(); }

    private static List<Map<String, Object>> asMaps(Object o) {
        List<Map<String, Object>> out = new ArrayList<>();
        if (o instanceof List<?> list) {
            for (Object e : list) if (e instanceof Map<?, ?> m) out.add((Map<String, Object>) m);
        }
        return out;
    }

    private static List<?> list(Object o) {
        return o instanceof List<?> l ? l : List.of();
    }

    private static Map<String, String> asStrings(Object o) {
        Map<String, String> out = new LinkedHashMap<>();
        if (o instanceof Map<?, ?> m) {
            for (Map.Entry<?, ?> e : m.entrySet()) {
                if (e.getKey() != null && e.getValue() != null) {
                    out.put(String.valueOf(e.getKey()), String.valueOf(e.getValue()));
                }
            }
        }
        return out;
    }

    private static String str(Object o) {
        return o == null ? null : String.valueOf(o);
    }

    private static Boolean asBool(Object o) {
        if (o instanceof Boolean b) return b;
        if (o instanceof String s) return Boolean.parseBoolean(s);
        return null;
    }
}
