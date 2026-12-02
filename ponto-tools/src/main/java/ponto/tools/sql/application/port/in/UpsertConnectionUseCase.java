package ponto.tools.sql.application.port.in;

import java.io.IOException;
import java.util.Map;

public interface UpsertConnectionUseCase {
    Map<String, Object> execute(Map<String, Object> connection) throws IOException;
}
