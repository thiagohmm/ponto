package ponto.application.port.out;

import java.util.Map;

/** Outbound port for persisted HTTP client collections synced with the server. */
public interface HttpClientCollectionRepository {
    Map<String, Object> load();
    Map<String, Object> save(String blobJson);
}
