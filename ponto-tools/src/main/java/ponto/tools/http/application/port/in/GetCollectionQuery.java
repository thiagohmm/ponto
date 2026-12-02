package ponto.tools.http.application.port.in;

import java.io.IOException;
import java.util.Map;

public interface GetCollectionQuery {
    Map<String, Object> execute() throws IOException;
}
