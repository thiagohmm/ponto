package ponto.bootstrap;

import ponto.application.port.in.httpclient.*;
import ponto.application.port.out.HttpClientCollectionRepository;
import ponto.application.usecase.httpclient.*;

/** Composition root for the HTTP client collection context. */
final class HttpClientWiring {

    private final GetHttpClientCollectionQuery getHttpClientCollection;
    private final SaveHttpClientCollectionUseCase saveHttpClientCollection;

    HttpClientWiring(HttpClientCollectionRepository repo) {
        this.getHttpClientCollection = new GetHttpClientCollectionInteractor(repo);
        this.saveHttpClientCollection = new SaveHttpClientCollectionInteractor(repo);
    }

    GetHttpClientCollectionQuery getHttpClientCollection() { return getHttpClientCollection; }
    SaveHttpClientCollectionUseCase saveHttpClientCollection() { return saveHttpClientCollection; }
}
