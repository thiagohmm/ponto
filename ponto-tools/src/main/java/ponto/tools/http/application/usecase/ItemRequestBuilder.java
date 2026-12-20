package ponto.tools.http.application.usecase;

import ponto.tools.http.application.port.in.SendHttpRequestUseCase;
import ponto.tools.http.application.port.out.JsonPort;
import ponto.tools.http.domain.DeclarativeTests;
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
 * Converts a collection item (already interpolated with its effective
 * variables) into a {@link SendHttpRequestUseCase.SendCommand}, applying the
 * item's auth, extracts and SSL/proxy/AWS settings. Shared by the collection
 * runner and by monitors so backend executions behave exactly like manual ones
 * (environments, secrets via keychain, OAuth2, SigV4, cookie jars).
 */
final class ItemRequestBuilder {

    private static final Pattern VAR_RE = Pattern.compile("\\{\\{\\s*([\\w.\\-]+)\\s*}}");

    private ItemRequestBuilder() { }

    record Built(SendHttpRequestUseCase.SendCommand command, List<DeclarativeTests.TestSpec> tests) { }

    static Built build(Map<String, Object> item, Map<String, String> vars, String envId, String requestId) {
        String itemId = str(item.get("id"));
        String method = str(item.get("method"));
        if (method == null || method.isBlank()) method = "GET";
        String url = interpolate(str(item.get("url")), vars);
        List<HttpModels.Header> headers = new ArrayList<>();
        for (Map<String, Object> h : asMaps(item.get("headers"))) {
            Boolean enabled = h.get("enabled") == null ? Boolean.TRUE : asBool(h.get("enabled"));
            if (enabled == null || !enabled) continue;
            String hn = interpolate(str(h.get("name")), vars);
            if (hn == null || hn.isBlank()) continue;
            headers.add(new HttpModels.Header(hn, interpolate(str(h.get("value")), vars)));
        }
        String body = interpolate(bodyForSend(item, vars), vars);
        applyAuth(item, vars, headers);

        List<String> secretKeys = new ArrayList<>();
        for (Object k : list(item.get("secretVars"))) secretKeys.add(String.valueOf(k));

        List<HttpModels.Extract> extracts = new ArrayList<>();
        for (Map<String, Object> e : asMaps(item.get("extracts"))) {
            String var = interpolate(str(e.get("var")), vars);
            if (var == null || var.isBlank()) continue;
            Boolean enabled = e.get("enabled") == null ? Boolean.TRUE : asBool(e.get("enabled"));
            if (enabled != null && !enabled) continue;
            extracts.add(new HttpModels.Extract(var, str(e.get("kind")), interpolate(str(e.get("path")), vars)));
        }

        List<DeclarativeTests.TestSpec> tests = new ArrayList<>();
        for (Map<String, Object> t : asMaps(item.get("tests"))) {
            tests.add(new DeclarativeTests.TestSpec(
                    str(t.get("id")), str(t.get("target")), str(t.get("op")), str(t.get("expected")),
                    str(t.get("header")), str(t.get("path")),
                    t.get("enabled") == null ? null : asBool(t.get("enabled"))));
        }

        String oauthConnectionId = item.get("auth") instanceof Map<?, ?> auth
                && "oauth2".equalsIgnoreCase(String.valueOf(auth.get("type"))) && itemId != null
                ? "req_" + itemId.replaceFirst("[^A-Za-z0-9_-]", "_") : null;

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
                String akid = interpolate(str(auth2.get("accessKeyId")), vars);
                String secret = interpolate(str(auth2.get("secretAccessKey")), vars);
                if (notBlank(akid) && notBlank(secret)) {
                    aws = new HttpModels.HttpExecutorAws(akid, secret, str(auth2.get("sessionToken")),
                            str(auth2.get("region")), str(auth2.get("service")));
                }
            }
        }

        long maxBytes = item.get("maxBytes") instanceof Number n ? n.longValue() : 0;
        String cookieJarId = envId != null && !envId.isBlank() ? "env:" + envId : null;
        int timeout = item.get("timeoutSeconds") instanceof Number n ? n.intValue() : 30;
        SendHttpRequestUseCase.SendCommand cmd = new SendHttpRequestUseCase.SendCommand(
                method.toUpperCase(Locale.ROOT), url, headers, body,
                item.get("followRedirects") == null || asBool(item.get("followRedirects")),
                timeout, maxBytes, false, secretKeys, oauthConnectionId, requestId, extracts, tls, proxy, aws, cookieJarId);
        return new Built(cmd, tests);
    }

    /** Effective variables: collection &lt; environment &lt; item vars (secrets excluded). */
    static Map<String, String> effectiveVars(Map<String, Object> collection, String envId, Map<String, Object> item) {
        Map<String, String> vars = new LinkedHashMap<>();
        asStrings(collection.get("collectionVariables")).forEach(vars::put);
        for (Map<String, Object> e : asMaps(collection.get("environments"))) {
            if (envId != null && envId.equals(str(e.get("id")))) {
                asStrings(e.get("variables")).forEach(vars::put);
                break;
            }
        }
        if (item != null) asStrings(item.get("vars")).forEach(vars::put);
        return vars;
    }

    static String interpolate(String text, Map<String, String> vars) {
        if (text == null || text.isEmpty()) return text == null ? "" : text;
        Matcher m = VAR_RE.matcher(text);
        StringBuilder sb = new StringBuilder();
        while (m.find()) {
            String value = vars.get(m.group(1));
            m.appendReplacement(sb, Matcher.quoteReplacement(value != null ? value : m.group()));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    static void applyAuth(Map<String, Object> item, Map<String, String> vars, List<HttpModels.Header> headers) {
        if (!(item.get("auth") instanceof Map<?, ?> authObj)) return;
        Map<String, Object> auth = (Map<String, Object>) authObj;
        String type = String.valueOf(auth.getOrDefault("type", "none")).toLowerCase(Locale.ROOT);
        switch (type) {
            case "bearer" -> {
                String token = interpolate(str(auth.get("token")), vars);
                if (token != null && !token.isBlank()) setHeader(headers, "Authorization", "Bearer " + token);
            }
            case "basic" -> {
                String user = interpolate(str(auth.get("username")), vars);
                String pass = interpolate(str(auth.get("password")), vars);
                String creds = (user == null ? "" : user) + ":" + (pass == null ? "" : pass);
                setHeader(headers, "Authorization", "Basic " + Base64.getEncoder().encodeToString(creds.getBytes(StandardCharsets.UTF_8)));
            }
            case "apikey" -> {
                if ("query".equalsIgnoreCase(String.valueOf(auth.getOrDefault("in", "header")))) return;
                String key = interpolate(str(auth.get("key")), vars);
                String value = interpolate(str(auth.get("value")), vars);
                if (key != null && !key.isBlank()) setHeader(headers, key, value == null ? "" : value);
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
        return java.net.URLEncoder.encode(s == null ? "" : s, StandardCharsets.UTF_8);
    }

    static List<Map<String, Object>> asMaps(Object o) {
        List<Map<String, Object>> out = new ArrayList<>();
        if (o instanceof List<?> l) for (Object e : l) if (e instanceof Map<?, ?> m) out.add((Map<String, Object>) m);
        return out;
    }

    private static List<?> list(Object o) { return o instanceof List<?> l ? l : List.of(); }

    static Map<String, String> asStrings(Object o) {
        Map<String, String> out = new LinkedHashMap<>();
        if (o instanceof Map<?, ?> m)
            for (Map.Entry<?, ?> e : m.entrySet())
                if (e.getKey() != null && e.getValue() != null) out.put(String.valueOf(e.getKey()), String.valueOf(e.getValue()));
        return out;
    }

    static String str(Object o) { return o == null ? null : String.valueOf(o); }
    private static boolean notBlank(String s) { return s != null && !s.isBlank(); }
    private static Boolean asBool(Object o) {
        if (o instanceof Boolean b) return b;
        if (o instanceof String s) return Boolean.parseBoolean(s);
        return null;
    }
}
