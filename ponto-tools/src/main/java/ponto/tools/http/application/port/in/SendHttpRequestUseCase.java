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
            String oauthConnectionId
    ) { }

    record SendResult(
            HttpModels.HttpResponse response,
            String resolvedUrl,
            String mappedFrom,
            long maxBytes,
            Map<String, Object> oauthJwtHeader,
            Map<String, Object> oauthJwtPayload
    ) { }

    SendResult execute(SendCommand cmd);
    long defaultMaxBytes();
}
