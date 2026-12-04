package ponto.tools.http.application.port.out;

import ponto.tools.http.domain.HttpModels;

public interface HttpClientPort {
    HttpModels.HttpResponse send(HttpModels.HttpRequest req);

    /** Cancels an in-flight request registered under {@code requestId}. Default: no-op. */
    default boolean cancel(String requestId) { return false; }
}
