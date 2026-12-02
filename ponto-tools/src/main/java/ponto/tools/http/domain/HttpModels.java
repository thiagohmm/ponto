package ponto.tools.http.domain;

import java.util.List;
import java.util.Map;

/** Pure domain DTOs for the local HTTP client. */
public final class HttpModels {
    private HttpModels() { }

    public static final long DEFAULT_MAX_BYTES = 8L * 1024 * 1024;
    public static final long MAX_ALLOWED_BYTES = 64L * 1024 * 1024;

    public record Header(String name, String value) { }

    public record HttpRequest(
            String method,
            String url,
            List<Header> headers,
            String body,
            boolean followRedirects,
            int timeoutSeconds,
            long maxBytes
    ) {
        public HttpRequest(String method, String url, List<Header> headers, String body,
                           boolean followRedirects, int timeoutSeconds) {
            this(method, url, headers, body, followRedirects, timeoutSeconds, DEFAULT_MAX_BYTES);
        }
    }

    public record HttpResponse(
            int status,
            String statusText,
            List<Header> headers,
            String body,
            boolean bodyBase64,
            String contentType,
            long elapsedMs,
            String error,
            boolean truncated,
            long truncatedBytes
    ) {
        public HttpResponse(int status, String statusText, List<Header> headers, String body,
                            boolean bodyBase64, String contentType, long elapsedMs, String error) {
            this(status, statusText, headers, body, bodyBase64, contentType, elapsedMs, error, false, 0);
        }
    }

    public record RemoteConfig(String url, String user, String password, int companyId, boolean enabled) { }

    public record OpenApiDraft(String name, String method, String url, List<Map<String, Object>> headers,
                               String body, String authType, Map<String, Object> auth, String notes, String pathKey) { }

    public record OpenApiResult(List<OpenApiDraft> drafts, Map<String, Object> meta) { }

    public enum OpenApiInput { URL, FILE, TEXT }
}
