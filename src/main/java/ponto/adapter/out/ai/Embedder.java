package ponto.adapter.out.ai;

import ponto.application.port.out.EmbeddingPort;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/**
 * Optional local Ollama embeddings client for semantic search over notes.
 * Never writes to the database and never throws: failures degrade to empty
 * results so the caller can fall back to text search.
 *
 * Env:
 *   PONTO_ASSIST=0          disable entirely
 *   PONTO_OLLAMA_URL        default http://127.0.0.1:11434
 *   PONTO_EMBED_MODEL       default nomic-embed-text
 */
public final class Embedder implements EmbeddingPort {

    public static final String ENV_ON = Assist.ENV_ON;
    public static final String ENV_URL = Assist.ENV_URL;
    public static final String ENV_MODEL = "PONTO_EMBED_MODEL";
    public static final String DEFAULT_MODEL = "nomic-embed-text";

    private static final Duration CONNECT = Duration.ofMillis(800);
    private static final Duration REQUEST = Duration.ofMillis(2500);

    private final URI base;
    private final String model;
    private final boolean enabled;
    private final HttpClient http;
    private final tools.jackson.databind.json.JsonMapper json = new tools.jackson.databind.json.JsonMapper();

    public Embedder(URI base, String model, boolean enabled) {
        this(base, model, enabled, HttpClient.newBuilder().connectTimeout(CONNECT).build());
    }

    /** Test hook with a custom client. */
    public Embedder(URI base, String model, boolean enabled, HttpClient http) {
        this.base = base;
        this.model = model == null || model.isBlank() ? DEFAULT_MODEL : model.trim();
        this.enabled = enabled;
        this.http = http;
    }

    public static Embedder env() {
        String off = envOr(ENV_ON);
        boolean on = !off.equals("0") && !off.equalsIgnoreCase("false") && !off.equalsIgnoreCase("off");
        String url = envOr(ENV_URL);
        if (url.isBlank()) url = Assist.DEFAULT_URL;
        while (url.endsWith("/")) url = url.substring(0, url.length() - 1);
        String model = envOr(ENV_MODEL);
        if (model.isBlank()) model = DEFAULT_MODEL;
        try {
            return new Embedder(URI.create(url), model, on);
        } catch (IllegalArgumentException e) {
            return new Embedder(URI.create(Assist.DEFAULT_URL), model, false);
        }
    }

    private static String envOr(String k) {
        String v = System.getenv(k);
        return v == null ? "" : v.trim();
    }

    public boolean enabled() { return enabled; }
    public String model() { return model; }

    /**
     * Embed one or more texts. Returns an empty list on any failure — the
     * search endpoint treats empty as "no semantic result" and falls back.
     */
    public List<List<Float>> embed(List<String> texts) {
        if (!enabled || texts == null || texts.isEmpty()) return List.of();
        List<String> cleaned = new ArrayList<>();
        for (String t : texts) {
            String s = t == null ? "" : t.trim();
            if (!s.isEmpty()) cleaned.add(clip(s, 8000));
        }
        if (cleaned.isEmpty()) return List.of();
        try {
            String body = "{\"model\":\"" + jsonEsc(model) + "\",\"input\":" + jsonList(cleaned) + "}";
            HttpRequest req = HttpRequest.newBuilder(base.resolve("/api/embed"))
                    .timeout(REQUEST)
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(body))
                    .build();
            HttpResponse<String> res = http.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (res.statusCode() != 200) return List.of();
            var tree = json.readTree(res.body());
            var arr = tree.get("embeddings");
            if (arr == null || !arr.isArray()) return List.of();
            List<List<Float>> out = new ArrayList<>();
            for (var row : arr) {
                List<Float> vec = new ArrayList<>();
                for (var v : row) {
                    if (v != null && v.isNumber()) vec.add((float) v.asDouble());
                }
                if (!vec.isEmpty()) out.add(vec);
            }
            return out;
        } catch (Exception e) {
            return List.of();
        }
    }

    /** Embed a single text, or null on failure. */
    public List<Float> embedOne(String text) {
        List<List<Float>> out = embed(List.of(text));
        return out.isEmpty() ? null : out.getFirst();
    }

    private static String jsonList(List<String> items) {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < items.size(); i++) {
            if (i > 0) sb.append(',');
            sb.append('"').append(jsonEsc(items.get(i))).append('"');
        }
        return sb.append(']').toString();
    }

    private static String jsonEsc(String s) {
        return s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n").replace("\r", "\\r").replace("\t", "\\t");
    }

    private static String clip(String s, int max) {
        return s == null || s.length() <= max ? s : s.substring(0, max);
    }
}
