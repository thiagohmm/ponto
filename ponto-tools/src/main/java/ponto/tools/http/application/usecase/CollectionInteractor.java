package ponto.tools.http.application.usecase;

import ponto.tools.http.application.port.in.GetCollectionQuery;
import ponto.tools.http.application.port.in.SaveCollectionUseCase;
import ponto.tools.http.application.port.out.CollectionStorePort;

import java.io.IOException;
import java.util.Map;

public final class CollectionInteractor implements GetCollectionQuery, SaveCollectionUseCase {
    private final CollectionStorePort store;
    public CollectionInteractor(CollectionStorePort store) { this.store = store; }
    @Override public Map<String, Object> execute() throws IOException { return store.load(); }
    @Override public Map<String, Object> execute(Map<String, Object> data) throws IOException { return store.save(data); }
}
