package ponto.application.port.in.sqlclient;

import java.util.Map;

public interface SaveSqlClientConnectionsUseCase {
    Map<String, Object> execute(String blobJson);
}
