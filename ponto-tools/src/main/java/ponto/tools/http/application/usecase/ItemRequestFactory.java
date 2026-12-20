package ponto.tools.http.application.usecase;

import ponto.tools.http.application.port.in.SendHttpRequestUseCase;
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
 * Builds a {@link SendHttpRequestUseCase.SendCommand} from a collection item
 * map (the same shape the sidebar editor produces). Shared by the collection
 * runner and the availability monitors so both interpret items identically:
 * variable interpolation, auth (none/basic/bearer/apiKey/oauth2/aws4), SSL and
 * proxy, form bodies and secret variable references.
 *
 * <p>Pure application logic — no framework imports, testable in isolation.
 */
public final class ItemRequestFactory {
    private ItemRequestFactory() { }

    static final Pattern VAR_RE = Pattern.compile("\\{\\{\\s*([\\w.\\-]+)\\s*}}");

    /** Effective variables for an item: base (collection + environment) + item vars. */
    public static Map<String, String> effectiveVars(Map<String, Object> item, Map<String, String> base) {
        Map<String, String> out = new LinkedHashMap<>(base);
        asStrings(item.get("vars")).forEach(out::put);
        return out;
    }

    /** Secret variable keys declared by the item (resolved through the keychain at send time). */
    public static List<String> secretKeysOf(Map<String, Object> item) {
        List<String> out = new ArrayList<>();
        for (Object k : list(item.get("secretVars"))) out.add(String.valueOf(k));
        return out;
    }

    /**
     * OAuth2 connection id an item (or a monitor derived from it) uses. The UI
     * connects with {@code req_<itemId>}; monitors keep the same connection
     * when they were created from an item, otherwise they use their own key.
     */
    public static String oauthConnectionId(Map<String, Object> item, String connectionKey) {
        if (!(item.get("auth") instanceof Map<?, ?> auth)) return null;
        if (!"oauth2".equalsIgnoreCase(String.valueOf(auth.get("type")))) return null;
        if (connectionKey == null || connectionKey.isBlank()) return null;
        return connectionKey.replaceAll("[^A-Za-z0-9_-]", "_");
    }

    /**
     * Full send command for an item. {@code timeoutOverrideSeconds} wins over
     * the item's own timeout (monitors use it to enforce their own timeout);
     * {@code maxBytesOverride} works the same way.
     */
    public static SendHttpRequestUseCase.SendCommand toCommand(Map<String, Object> item,
                                                               Map<String, String> vars,
                                                               String requestId,
                                                               String cookieJarId,
                                                               String oauthConnectionKey,
                                                               Integer timeoutOverrideSeconds,
                                                               Long maxBytesOverride,
                                                               List<HttpModels.Extract> extracts) {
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

        boolean followRedirects = item.get("followRedirects") == null || asBool(item.get("followRedirects"));
        long maxBytes = maxBytesOverride != null && maxBytesOverride > 0
                ? maxBytesOverride
                : (item.get("maxBytes") instanceof Number n ? n.longValue() : 0);
        int timeout = timeoutOverrideSeconds != null && timeoutOverrideSeconds > 0
                ? timeoutOverrideSeconds
                : (item.get("timeoutSeconds") instanceof Number n ? n.intValue() : 30);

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
        if (item.get("auth") instanceof Map<?, ?> authObj) {
            Map<String, Object> auth = (Map<String, Object>) authObj;
            if ("aws4".equalsIgnoreCase(String.valueOf(auth.getOrDefault("type", "")))) {
                String akid = interpolate(str(auth.get("accessKeyId")), vars);
                String secret = interpolate(str(auth.get("secretAccessKey")), vars);
                if (notBlank(akid) && notBlank(secret)) {
                    aws = new HttpModels.HttpExecutorAws(akid, secret, str(auth.get("sessionToken")),
                            str(auth.get("region")), str(auth.get("service")));
                }
            }
        }

        return new SendHttpRequestUseCase.SendCommand(
                method.toUpperCase(Locale.ROOT), url, headers, body, followRedirects,
                timeout, maxBytes, false, secretKeysOf(item),
                oauthConnectionId(item, oauthConnectionKey), requestId, extracts, tls, proxy, aws, cookieJarId);
    }

    /** Short "METHOD url" label used in runner results and monitor defaults. */
    public static String summaryOf(Map<String, Object> item) {
        String method = str(item.get("method"));
        String url = str(item.get("url"));
        if (url == null || url.isBlank()) return method == null ? "Request" : method;
        return (method == null ? "GET" : method) + " " + url;
    }

    public static String interpolate(String text, Map<String, String> vars) {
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

    @SuppressWarnings("unchecked")
    public static void applyAuth(Map<String, Object> item, Map<String, String> vars, List<HttpModels.Header> headers) {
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
                if ("query".equalsIgnoreCase(in)) return; // query keys are ignored by the runner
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
                Boolean enabled = p.get("enabled") == null || asBool(p.get("enabled"));
                if (enabled == null || !enabled) continue;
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

    @SuppressWarnings("unchecked")
    public static List<Map<String, Object>> asMaps(Object o) {
        List<Map<String, Object>> out = new ArrayList<>();
        if (o instanceof List<?> list) {
            for (Object e : list) if (e instanceof Map<?, ?> m) out.add((Map<String, Object>) m);
        }
        return out;
    }

    private static List<?> list(Object o) {
        return o instanceof List<?> l ? l : List.of();
    }

    @SuppressWarnings("unchecked")
    public static Map<String, String> asStrings(Object o) {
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

    public static String str(Object o) {
        return o == null ? null : String.valueOf(o);
    }

    public static boolean notBlank(String s) { return s != null && !s.isBlank(); }

    public static Boolean asBool(Object o) {
        if (o instanceof Boolean b) return b;
        if (o instanceof String s) return Boolean.parseBoolean(s);
        return null;
    }
}
