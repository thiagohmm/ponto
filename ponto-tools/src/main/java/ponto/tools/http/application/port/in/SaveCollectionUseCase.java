package ponto.tools.http.application.port.in;

import java.io.IOException;
import java.util.Map;

public interface SaveCollectionUseCase {
    Map<String, Object> execute(Map<String, Object> data) throws IOException;
}
