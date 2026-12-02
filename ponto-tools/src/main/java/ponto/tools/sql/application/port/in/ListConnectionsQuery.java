package ponto.tools.sql.application.port.in;

import java.io.IOException;
import java.util.Map;

public interface ListConnectionsQuery {
    Map<String, Object> execute() throws IOException;
}
