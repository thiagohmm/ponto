package ponto.application.port.in.httpclient;

/** Inbound ports for the HTTP client collection context. */
public interface HttpClientScope {
    GetHttpClientCollectionQuery getHttpClientCollection();
    SaveHttpClientCollectionUseCase saveHttpClientCollection();
}
