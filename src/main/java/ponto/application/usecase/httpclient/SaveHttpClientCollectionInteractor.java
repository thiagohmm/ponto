package ponto.application.usecase.httpclient;

import ponto.application.port.in.httpclient.SaveHttpClientCollectionUseCase;
import ponto.application.port.out.HttpClientCollectionRepository;
import java.util.Map;

public final class SaveHttpClientCollectionInteractor implements SaveHttpClientCollectionUseCase {
    private final HttpClientCollectionRepository repo;
    public SaveHttpClientCollectionInteractor(HttpClientCollectionRepository repo) { this.repo = repo; }
    @Override public Map<String, Object> execute(String blobJson) { return repo.save(blobJson); }
}
