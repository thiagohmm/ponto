package ponto.application.usecase.httpclient;

import ponto.application.port.in.httpclient.GetHttpClientCollectionQuery;
import ponto.application.port.out.HttpClientCollectionRepository;
import java.util.Map;

public final class GetHttpClientCollectionInteractor implements GetHttpClientCollectionQuery {
    private final HttpClientCollectionRepository repo;
    public GetHttpClientCollectionInteractor(HttpClientCollectionRepository repo) { this.repo = repo; }
    @Override public Map<String, Object> execute() { return repo.load(); }
}
