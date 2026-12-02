package ponto.application.port.in.httpclient;

import java.util.Map;

public interface SaveHttpClientCollectionUseCase {
    Map<String, Object> execute(String blobJson);
}
