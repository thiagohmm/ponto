package ponto.tools.http.application.port.in;

import ponto.tools.http.domain.HttpModels;
import java.util.List;
import java.util.Map;

public interface SendHttpRequestUseCase {
    record SendCommand(
            String method,
            String url,
            List<HttpModels.Header> headers,
            String body,
            boolean followRedirects,
            int timeoutSeconds,
            long maxBytes,
            boolean mapWindowsHost,
            List<String> secretKeys,
            String oauthConnectionId,
            String requestId,
            List<HttpModels.Extract> extracts,
            HttpModels.HttpExecutorTls tls,
            HttpModels.HttpExecutorProxy proxy,
            HttpModels.HttpExecutorAws aws,
            String cookieJarId,
            List<HttpModels.FilePart> files,
            String saveTo
    ) {
        public SendCommand(String method, String url, List<HttpModels.Header> headers, String body,
                           boolean followRedirects, int timeoutSeconds, long maxBytes,
                           boolean mapWindowsHost, List<String> secretKeys, String oauthConnectionId) {
            this(method, url, headers, body, followRedirects, timeoutSeconds, maxBytes,
                    mapWindowsHost, secretKeys, oauthConnectionId, null, null, null, null, null, null);
        }

        public SendCommand(String method, String url, List<HttpModels.Header> headers, String body,
                           boolean followRedirects, int timeoutSeconds, long maxBytes,
                           boolean mapWindowsHost, List<String> secretKeys, String oauthConnectionId,
                           String requestId) {
            this(method, url, headers, body, followRedirects, timeoutSeconds, maxBytes,
                    mapWindowsHost, secretKeys, oauthConnectionId, requestId, null, null, null, null, null);
        }

        public SendCommand(String method, String url, List<HttpModels.Header> headers, String body,
                           boolean followRedirects, int timeoutSeconds, long maxBytes,
                           boolean mapWindowsHost, List<String> secretKeys, String oauthConnectionId,
                           String requestId, List<HttpModels.Extract> extracts) {
            this(method, url, headers, body, followRedirects, timeoutSeconds, maxBytes,
                    mapWindowsHost, secretKeys, oauthConnectionId, requestId, extracts, null, null, null, null);
        }

        public SendCommand(String method, String url, List<HttpModels.Header> headers, String body,
                           boolean followRedirects, int timeoutSeconds, long maxBytes,
                           boolean mapWindowsHost, List<String> secretKeys, String oauthConnectionId,
                           String requestId, List<HttpModels.Extract> extracts,
                           HttpModels.HttpExecutorTls tls, HttpModels.HttpExecutorProxy proxy) {
            this(method, url, headers, body, followRedirects, timeoutSeconds, maxBytes,
                    mapWindowsHost, secretKeys, oauthConnectionId, requestId, extracts, tls, proxy, null, null, null, null);
        }

        public SendCommand(String method, String url, List<HttpModels.Header> headers, String body,
                           boolean followRedirects, int timeoutSeconds, long maxBytes,
                           boolean mapWindowsHost, List<String> secretKeys, String oauthConnectionId,
                           String requestId, List<HttpModels.Extract> extracts,
                           HttpModels.HttpExecutorTls tls, HttpModels.HttpExecutorProxy proxy,
                           HttpModels.HttpExecutorAws aws, String cookieJarId) {
            this(method, url, headers, body, followRedirects, timeoutSeconds, maxBytes,
                    mapWindowsHost, secretKeys, oauthConnectionId, requestId, extracts, tls, proxy, aws, cookieJarId, null, null);
        }
    }

    record SendResult(
            HttpModels.HttpResponse response,
            String resolvedUrl,
            String mappedFrom,
            long maxBytes,
            Map<String, Object> oauthJwtHeader,
            Map<String, Object> oauthJwtPayload,
            Map<String, String> extracted
    ) {
        public SendResult(HttpModels.HttpResponse response, String resolvedUrl, String mappedFrom,
                          long maxBytes, Map<String, Object> oauthJwtHeader, Map<String, Object> oauthJwtPayload) {
            this(response, resolvedUrl, mappedFrom, maxBytes, oauthJwtHeader, oauthJwtPayload, Map.of());
        }
    }

    SendResult execute(SendCommand cmd);
    long defaultMaxBytes();

    /** Cancels an in-flight request started with a {@code requestId}. */
    default boolean cancel(String requestId) { return false; }
}
