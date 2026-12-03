package ponto.tools.sql.application.port.out;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

public interface SqlProfileStorePort {
    Path path();
    long revision();
    List<Map<String, Object>> connections() throws IOException;
    List<Map<String, Object>> connectionsWithSecrets() throws IOException;
    Map<String, Object> get(String id) throws IOException;
    Map<String, Object> upsert(Map<String, Object> connection) throws IOException;
    void delete(String id) throws IOException;
}
