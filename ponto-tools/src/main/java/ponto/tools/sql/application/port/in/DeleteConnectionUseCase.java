package ponto.tools.sql.application.port.in;

import java.io.IOException;

public interface DeleteConnectionUseCase {
    void execute(String id) throws IOException;
}
