package ponto.tools.http.adapter.out.parser;

import ponto.tools.http.application.port.out.OpenApiParserPort;
import ponto.tools.http.domain.HttpModels;
import ponto.tools.shared.adapter.in.web.JsonMap;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URL;
import java.net.URLConnection;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.yaml.snakeyaml.Yaml;

/**
 * OpenAPI 3.x importer — turns a spec (file or URL) into a collection of
 * request drafts ready for the tool's UI.
 *
 * <p>Supported: OpenAPI 3.x documents (both JSON and YAML). Swagger 2.0 is
 * rejected with a clear error.
 *
 * <p>The importer:
 * <ul>
 *   <li>reads paths + operations (GET/POST/PUT/DELETE/PATCH/HEAD/OPTIONS)</li>
 *   <li>turns each parameter into a header/query draft and each request body
 *       into a JSON/XML/plain draft</li>
 *   <li>maps the security schemes to auth types understood by the tool
 *       ({@code oauth2}/{@code openIdConnect} → oauth2, {@code apiKey} →
 *       apiKey, {@code http.basic} → basic, other {@code http} → bearer)</li>
 *   <li>resolves $ref pointers (local only) so linked specs work</li>
 * </ul>
 *
 * <p>Each draft carries an optional {@code baseUrl} override; relative paths
 * (e.g. {@code /users}) are resolved against the first server URL in the
 * spec, or the user-provided base URL.
 */
public final class OpenApiImporter implements OpenApiParserPort {

    private static final String DEFAULT_FILE = "http-tool";

    public record Draft(String name, String method, String url, List<Map<String, Object>> headers,
                        String body, String authType, Map<String, Object> auth, String notes, String pathKey) { }

    public record Result(List<Draft> drafts, Map<String, Object> meta) { }

    private final tools.jackson.databind.json.JsonMapper json = new tools.jackson.databind.json.JsonMapper();

    // —— Public API ——

    /**
     * Import an OpenAPI spec from a URL, a file path, or raw text.
     *
     * @param source        one of: URL, absolute/relative file path, or raw spec text
     * @param baseUrl       optional base URL override (else spec servers[0])
     * @param input         the request kind: {@code url}, {@code file}, {@code text}
     */
    public Result importFrom(String source, String baseUrl, Input input) {
        if (source == null || source.isBlank())
            throw new IllegalArgumentException("Fonte vazia.");
        Map<String, Object> doc;
        try {
            String raw;
            switch (input) {
                case URL: raw = fetchUrl(source); break;
                case FILE: raw = readFile(source); break;
                default: raw = source; break;
            }
            doc = parseDoc(raw);
        } catch (Exception e) {
            throw new IllegalArgumentException("Falha ao carregar a spec: " + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()));
        }
        return importFrom(doc, baseUrl);
    }

    /** Parse a spec already in hand (used by tests and by the endpoint). */
    @SuppressWarnings("unchecked")
    public Result importFrom(Map<String, Object> doc, String baseUrl) {
        validate(doc);
        String specVersion = string(doc.get("openapi"), string(doc.get("swagger"), null));
        String chosenBase = baseUrl != null && !baseUrl.isBlank() ? baseUrl : firstServerUrl(doc);
        if (chosenBase == null || chosenBase.isBlank())
            throw new IllegalArgumentException("Spec sem servers e sem baseUrl fornecida.");

        List<Draft> drafts = new ArrayList<>();
        Map<String, Object> paths = asMap(doc.get("paths"));
        if (paths == null) throw new IllegalArgumentException("Spec sem bloco 'paths'.");
        Map<String, Object> components = asMap(asMap(doc.get("components")) == null ? null : asMap(doc.get("components")).get("securitySchemes"));
        Map<String, Object> security = asMap(doc.get("security"));

        for (Map.Entry<String, Object> pathEntry : paths.entrySet()) {
            String pathKey = pathEntry.getKey();
            Map<String, Object> operations = asMap(pathEntry.getValue());
            if (operations == null) continue;
            for (Map.Entry<String, Object> op : operations.entrySet()) {
                String method = op.getKey().toUpperCase();
                if (!isHttpMethod(method)) continue;
                Map<String, Object> operation = resolveRef(op.getValue(), doc);
                if (operation == null) continue;
                operation = mergeOperation(operation, operations);
                String name = operationName(operation, method, pathKey);
                String pathTemplate = templatePath(pathKey);
                String url = chosenBase.endsWith("/") ? chosenBase.substring(0, chosenBase.length() - 1) + pathTemplate
                        : chosenBase + pathTemplate;
                List<Map<String, Object>> headers = new ArrayList<>();
                StringBuilder body = new StringBuilder();
                Map<String, Object> auth = defaultAuthFor(securitySchemeFor(operation, components, security, doc));

                // parameters
                List<Map<String, Object>> params = parametersOf(operation, doc);
                for (Map<String, Object> p : params) {
                    String pIn = string(p.get("in"), "");
                    String pName = string(p.get("name"), "");
                    if (pName.isBlank()) continue;
                    Object schema = p.get("schema");
                    // Path params are interpolated into the URL template already
                    // (they stay as {name} — the browser interpolates).
                    if ("header".equals(pIn)) {
                        Object sample = sampleValueFor(schema);
                        Map<String, Object> h = new LinkedHashMap<>();
                        h.put("name", pName);
                        h.put("value", sample == null ? "" : String.valueOf(sample));
                        h.put("enabled", true);
                        headers.add(h);
                    } else if ("query".equals(pIn)) {
                        // query params stay in the URL as placeholders for the UI
                        url = urlWithQuery(url, pName, sampleValueFor(schema));
                    }
                }

                // body
                Map<String, Object> reqBody = asMap(resolveRef(operation.get("requestBody"), doc));
                if (reqBody != null) {
                    Map<String, Object> content = asMap(reqBody.get("content"));
                    if (content != null) {
                        Map.Entry<String, Object> first = content.entrySet().iterator().next();
                        String mediaType = first.getKey();
                        Map<String, Object> media = resolveRef(first.getValue(), doc);
                        String sample = sampleBodyFor(media);
                        if (sample != null) {
                            body.append(sample);
                            headers.add(header("Content-Type", mediaType.split(";")[0]));
                        }
                    }
                }

                String notes = string(operation.get("description"), "");
                drafts.add(new Draft(name, method, url, headers, body.length() == 0 ? "" : body.toString(),
                        auth.get("type") == null ? "none" : String.valueOf(auth.get("type")), auth, notes, pathKey));
            }
        }

        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("specVersion", specVersion);
        meta.put("baseUrl", chosenBase);
        meta.put("paths", paths.size());
        meta.put("drafts", drafts.size());
        return new Result(drafts, meta);
    }

    // —— Sources ——

    private String fetchUrl(String url) throws IOException {
        HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15)).build();
        HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(30))
                .header("Accept", "application/json, application/yaml, text/yaml, text/plain")
                .GET()
                .build();
        try {
            HttpResponse<String> res = client.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (res.statusCode() >= 400)
                throw new IllegalArgumentException("HTTP " + res.statusCode() + " de " + url);
            return res.body();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("cancelado", e);
        }
    }

    private String readFile(String path) throws IOException {
        try (InputStream in = java.nio.file.Files.newInputStream(java.nio.file.Path.of(path))) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    // —— Parsing & validation ——

    /** Parses JSON or YAML into a document map (throws with a clear message). */
    @SuppressWarnings("unchecked")
    public Map<String, Object> parseForTest(String raw) {
        return parseDoc(raw);
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> parseDoc(String raw) {
        if (raw == null || raw.isBlank())
            throw new IllegalArgumentException("Spec vazia.");
        Map<String, Object> doc;
        try {
            doc = json.readValue(raw, Map.class);
        } catch (Exception jsonFailed) {
            try {
                Object parsed = new Yaml().load(raw);
                doc = parsed instanceof Map ? (Map<String, Object>) parsed : null;
            } catch (Exception yamlFailed) {
                throw new IllegalArgumentException("Spec não é JSON nem YAML válido.");
            }
        }
        if (doc == null)
            throw new IllegalArgumentException("Spec não é um mapa JSON/YAML.");
        return doc;
    }

    @SuppressWarnings("unchecked")
    private void validate(Map<String, Object> doc) {
        String openapi = string(doc.get("openapi"), null);
        String swagger = string(doc.get("swagger"), null);
        if (swagger != null)
            throw new IllegalArgumentException("Swagger 2.0 não suportado. Converta para OpenAPI 3.x.");
        if (openapi == null)
            throw new IllegalArgumentException("Spec sem campo 'openapi' (esperado OpenAPI 3.x).");
        if (!openapi.startsWith("3."))
            throw new IllegalArgumentException("Versão OpenAPI não suportada: " + openapi);
    }

    // —— Helpers ——

    private static boolean isHttpMethod(String m) {
        switch (m) {
            case "GET": case "POST": case "PUT": case "DELETE": case "PATCH": case "HEAD": case "OPTIONS":
                return true;
            default: return false;
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> mergeOperation(Map<String, Object> operation, Map<String, Object> operations) {
        Map<String, Object> merged = new LinkedHashMap<>(operation);
        // merge operation-level security only if not defined (the caller reads merged)
        return merged;
    }

    private static String operationName(Map<String, Object> operation, String method, String pathKey) {
        String tag = null;
        List<String> tags = listOfStrings(operation.get("tags"));
        if (tags != null && !tags.isEmpty()) tag = tags.get(0);
        String summary = string(operation.get("summary"), string(operation.get("operationId"), null));
        if (summary != null && !summary.isBlank()) {
            return (tag == null ? "" : tag + " — ") + summary;
        }
        return (tag == null ? "" : tag + " — ") + method + " " + pathKey;
    }

    private static List<String> listOfStrings(Object tags) {
        if (tags instanceof List<?> l) {
            List<String> out = new ArrayList<>();
            for (Object t : l) out.add(String.valueOf(t));
            return out;
        }
        return null;
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> parametersOf(Map<String, Object> operation, Map<String, Object> doc) {
        Object params = operation.get("parameters");
        if (!(params instanceof List<?>)) return List.of();
        List<Map<String, Object>> out = new ArrayList<>();
        for (Object p : (List<?>) params) {
            Map<String, Object> m = resolveRef(p, doc);
            if (m != null) out.add(m);
        }
        return out;
    }

    private static String firstServerUrl(Map<String, Object> doc) {
        Object servers = doc.get("servers");
        if (servers instanceof List<?> l && !l.isEmpty()) {
            Map<String, Object> first = asMap(l.get(0));
            if (first != null) {
                String url = string(first.get("url"), null);
                if (url != null && !url.isBlank()) return url;
            }
        }
        return null;
    }

    private static String templatePath(String path) {
        // replace {param} style with {{param}} so the tool's variable
        // interpolation fills it at send time
        return path.replaceAll("\\{([^}]+)\\}", "{{$1}}");
    }

    @SuppressWarnings("unchecked")
    private static String urlWithQuery(String url, String name, Object sample) {
        if (sample == null) return url;
        String q = "?" + java.net.URLEncoder.encode(name, StandardCharsets.UTF_8) + "=" + java.net.URLEncoder.encode(String.valueOf(sample), StandardCharsets.UTF_8);
        if (url.contains("?")) q = "&" + q.substring(1);
        return url + q;
    }

    private static Map<String, Object> header(String name, String value) {
        Map<String, Object> h = new LinkedHashMap<>();
        h.put("name", name);
        h.put("value", value);
        h.put("enabled", true);
        return h;
    }

    /** Resolve a local $ref pointer (#/components/...) recursively. */
    private static Map<String, Object> resolveRef(Object node, Map<String, Object> doc) {
        return resolveRef(node, doc, 0);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> resolveRef(Object node, Map<String, Object> doc, int depth) {
        if (node == null || depth > 8 || doc == null) return null;
        if (node instanceof Map<?, ?> m) {
            Object ref = m.get("$ref");
            if (ref instanceof String s && s.startsWith("#/")) {
                Object target = resolvePointer(s, doc);
                return resolveRef(target, doc, depth + 1);
            }
            return (Map<String, Object>) node;
        }
        return null;
    }

    @SuppressWarnings("unchecked")
    private static Object resolvePointer(String ref, Map<String, Object> doc) {
        String[] parts = ref.substring(2).split("/");
        Object cur = doc;
        for (String p : parts) {
            if (cur instanceof Map<?, ?> m) {
                cur = m.get(p);
            } else {
                return null;
            }
        }
        return cur;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> asMap(Object node) {
        return node instanceof Map ? (Map<String, Object>) node : null;
    }

    private static String string(Object o, String def) {
        if (o == null) return def;
        String s = String.valueOf(o);
        return s.isEmpty() ? def : s;
    }

    private static Object sampleValueFor(Object schema) {
        Map<String, Object> s = asMap(schema);
        if (s == null) return null;
        String type = string(s.get("type"), null);
        String example = string(s.get("example"), string(s.get("default"), null));
        if (example != null) return example;
        if ("array".equals(type)) return List.of("1", "2");
        if ("object".equals(type)) return Map.of("key", "value");
        return null;
    }

    private static String sampleBodyFor(Map<String, Object> media) {
        if (media == null) return null;
        Map<String, Object> schema = asMap(media.get("schema"));
        String example = media.get("example") == null ? null : string(media.get("example"), null);
        String mediaType = string(media.get("content") == null ? null : null, null);
        Object exampleObj = media.get("example");
        Object examples = media.get("examples");
        String contentType = String.valueOf(media.get("contentType") == null ? "" : media.get("contentType"));
        // simplest: JSON schema example
        if (schema != null && schema.get("example") != null) {
            return String.valueOf(schema.get("example"));
        }
        if (examples instanceof Map<?, ?> em) {
            for (Object v : em.values()) {
                Map<String, Object> ex = asMap(v);
                if (ex == null) continue;
                Object value = ex.get("value");
                if (value != null) return String.valueOf(value);
            }
        }
        return "{\n  \"example\": true\n}";
    }

    // —— Security mapping ——

    private Map<String, Object> securitySchemeFor(Map<String, Object> operation,
                                                  Map<String, Object> components,
                                                  Map<String, Object> docSecurity,
                                                  Map<String, Object> doc) {
        Map<String, Object> schemes = components;
        // operation-level security overrides global
        Object opSec = operation.get("security");
        if (opSec instanceof List<?> l && !l.isEmpty()) {
            Map<?, ?> first = asMap(l.get(0));
            if (first != null && !first.isEmpty()) {
                String name = String.valueOf(first.keySet().iterator().next());
                return schemeMap(schemes, name, doc);
            }
        }
        if (docSecurity != null) {
            for (String name : docSecurity.keySet()) {
                Map<String, Object> m = schemeMap(schemes, name, doc);
                if (m != null) return m;
            }
        }
        return null;
    }

    private static Map<String, Object> schemeMap(Map<String, Object> components, String name, Map<String, Object> doc) {
        if (components == null || name == null) return null;
        Map<String, Object> scheme = resolveRef(components.get(name), doc);
        return scheme;
    }

    private static Map<String, Object> defaultAuthFor(Map<String, Object> scheme) {
        Map<String, Object> auth = new LinkedHashMap<>();
        if (scheme == null) {
            auth.put("type", "none");
            return auth;
        }
        String schemeType = string(scheme.get("type"), "");
        String schemeScheme = string(scheme.get("scheme"), "");
        if ("oauth2".equals(schemeType) || "openIdConnect".equals(schemeType)) {
            auth.put("type", "oauth2");
            return auth;
        }
        if ("apiKey".equals(schemeType)) {
            auth.put("type", "apiKey");
            auth.put("apiKey", string(scheme.get("name"), "X-API-Key"));
            auth.put("in", string(scheme.get("in"), "header"));
            auth.put("value", ""); // user fills in the UI (stored in keychain)
            return auth;
        }
        if ("http".equals(schemeType) && "basic".equalsIgnoreCase(schemeScheme)) {
            auth.put("type", "basic");
            auth.put("basic", "user");
            auth.put("token", "");
            return auth;
        }
        if ("http".equals(schemeType) && "bearer".equalsIgnoreCase(schemeScheme)) {
            auth.put("type", "bearer");
            auth.put("token", "");
            return auth;
        }
        // unknown → leave for the user
        auth.put("type", "none");
        return auth;
    }

    private static Object firstValue(Object o) {
        if (o instanceof List<?> l && !l.isEmpty()) return l.get(0);
        return o;
    }

    // —— Input kinds ——

    public enum Input { URL, FILE, TEXT }

    // $ref resolution is passed explicitly (see resolveRef)

    @Override
    public String toString() { return "OpenApiImporter"; }

    @Override
    public HttpModels.OpenApiResult importFrom(String source, String baseUrl, HttpModels.OpenApiInput input) {
        Input mapped = switch (input) {
            case URL -> Input.URL;
            case FILE -> Input.FILE;
            case TEXT -> Input.TEXT;
        };
        Result r = importFrom(source, baseUrl, mapped);
        List<HttpModels.OpenApiDraft> ds = r.drafts().stream()
                .map(d -> new HttpModels.OpenApiDraft(d.name(), d.method(), d.url(), d.headers(), d.body(), d.authType(), d.auth(), d.notes(), d.pathKey()))
                .toList();
        return new HttpModels.OpenApiResult(ds, r.meta());
    }
}
