package ponto.tools.http.application.port.out;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Map;

public interface CollectionStorePort {
    Path path();
    long revision();
    Map<String, Object> load() throws IOException;
    Map<String, Object> save(Map<String, Object> data) throws IOException;
}
