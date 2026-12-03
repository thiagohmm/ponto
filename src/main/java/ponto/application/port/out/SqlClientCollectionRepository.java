package ponto.application.port.out;

import java.util.Map;

/** Outbound port for persisted SQL client connections synced with the server. */
public interface SqlClientCollectionRepository {
    Map<String, Object> load();
    Map<String, Object> save(String blobJson);
}
