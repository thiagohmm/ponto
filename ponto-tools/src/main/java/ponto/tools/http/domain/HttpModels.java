package ponto.tools.http.domain;

import java.util.List;
import java.util.Map;

/** Pure domain DTOs for the local HTTP client. */
public final class HttpModels {
    private HttpModels() { }

    public static final long DEFAULT_MAX_BYTES = 8L * 1024 * 1024;
    public static final long MAX_ALLOWED_BYTES = 64L * 1024 * 1024;

    public record Header(String name, String value) { }

    /** One file part of a multipart/form-data upload (base64-encoded content). */
    public record FilePart(String name, String filename, String contentType, String base64) { }

    public record HttpRequest(
            String method,
            String url,
            List<Header> headers,
            String body,
            boolean followRedirects,
            int timeoutSeconds,
            long maxBytes,
            String bodyBase64,
            String contentType,
            List<FilePart> files,
            String requestId,
            HttpExecutorTls tls,
            HttpExecutorProxy proxy,
            String cookieJarId,
            String saveTo
    ) {
        public HttpRequest(String method, String url, List<Header> headers, String body,
                           boolean followRedirects, int timeoutSeconds) {
            this(method, url, headers, body, followRedirects, timeoutSeconds, DEFAULT_MAX_BYTES,
                    null, null, null, null, null, null, null, null);
        }

        public HttpRequest(String method, String url, List<Header> headers, String body,
                           boolean followRedirects, int timeoutSeconds, long maxBytes) {
            this(method, url, headers, body, followRedirects, timeoutSeconds, maxBytes,
                    null, null, null, null, null, null, null, null);
        }

        public HttpRequest(String method, String url, List<Header> headers, String body,
                           boolean followRedirects, int timeoutSeconds, long maxBytes, String bodyBase64,
                           String contentType, List<FilePart> files, String requestId,
                           HttpExecutorTls tls, HttpExecutorProxy proxy) {
            this(method, url, headers, body, followRedirects, timeoutSeconds, maxBytes, bodyBase64,
                    contentType, files, requestId, tls, proxy, null, null);
        }

        public HttpRequest(String method, String url, List<Header> headers, String body,
                           boolean followRedirects, int timeoutSeconds, long maxBytes, String bodyBase64,
                           String contentType, List<FilePart> files, String requestId,
                           HttpExecutorTls tls, HttpExecutorProxy proxy, String cookieJarId) {
            this(method, url, headers, body, followRedirects, timeoutSeconds, maxBytes, bodyBase64,
                    contentType, files, requestId, tls, proxy, cookieJarId, null);
        }
    }

    /** TLS/mTLS config carried on the domain model (adapter maps to executor options). */
    public record HttpExecutorTls(String trustStorePath, String trustStorePassword,
                                  String keyStorePath, String keyStorePassword,
                                  boolean allowAllCertificates) { }

    public record HttpExecutorProxy(String host, int port, String username, String password) { }

    /** AWS SigV4 request signing configuration (Fase 5). */
    public record HttpExecutorAws(String accessKeyId, String secretAccessKey,
                                  String sessionToken, String region, String service) { }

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
            long truncatedBytes,
            long bodyBytes,
            String savedTo
    ) {
        public HttpResponse(int status, String statusText, List<Header> headers, String body,
                       boolean bodyBase64, String contentType, long elapsedMs, String error) {
            this(status, statusText, headers, body, bodyBase64, contentType, elapsedMs, error, false, 0,
                    body == null ? 0 : body.getBytes(java.nio.charset.StandardCharsets.UTF_8).length, null);
        }

        public HttpResponse(int status, String statusText, List<Header> headers, String body,
                       boolean bodyBase64, String contentType, long elapsedMs, String error,
                       boolean truncated, long truncatedBytes) {
            this(status, statusText, headers, body, bodyBase64, contentType, elapsedMs, error,
                    truncated, truncatedBytes,
                    body == null ? 0 : body.getBytes(java.nio.charset.StandardCharsets.UTF_8).length, null);
        }

        public HttpResponse(int status, String statusText, List<Header> headers, String body,
                       boolean bodyBase64, String contentType, long elapsedMs, String error,
                       boolean truncated, long truncatedBytes, long bodyBytes) {
            this(status, statusText, headers, body, bodyBase64, contentType, elapsedMs, error,
                    truncated, truncatedBytes, bodyBytes, null);
        }
    }

    public record RemoteConfig(String url, String user, String password, int companyId, boolean enabled) { }

    /**
     * Estado da última tentativa de sincronização com o servidor remoto. A UI
     * usa isso para mostrar "sincronizado / fora do ar, tentando de novo em Ns"
     * sem nunca esperar a rede.
     */
    public record SyncState(boolean ok, String at, String error, boolean running, int retryInSeconds) {
        public static final SyncState IDLE = new SyncState(false, null, null, false, 0);
    }

    /**
     * Response extraction (Fase 2): after a response, save a value into an
     * environment variable. kind: json | header | cookie | status | body | token.
     * path is a JSON path (json/token), a header name (header) or a cookie name (cookie).
     */
    public record Extract(String var, String kind, String path, Boolean enabled) {
        public Extract(String var, String kind, String path) { this(var, kind, path, null); }
    }

    public record OpenApiDraft(String name, String method, String url, List<Map<String, Object>> headers,
                               String body, String authType, Map<String, Object> auth, String notes, String pathKey) { }

    public record OpenApiResult(List<OpenApiDraft> drafts, Map<String, Object> meta) { }

    public enum OpenApiInput { URL, FILE, TEXT }
}