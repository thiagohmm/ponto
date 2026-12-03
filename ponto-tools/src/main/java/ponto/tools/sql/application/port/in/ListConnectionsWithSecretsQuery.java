package ponto.tools.sql.application.port.in;

import java.io.IOException;
import java.util.List;
import java.util.Map;

public interface ListConnectionsWithSecretsQuery {
    List<Map<String, Object>> listWithSecrets() throws IOException;
}
