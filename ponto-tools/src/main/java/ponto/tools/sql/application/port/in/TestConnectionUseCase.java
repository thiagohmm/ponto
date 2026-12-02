package ponto.tools.sql.application.port.in;

import ponto.tools.sql.domain.SqlModels;
import java.util.Map;

public interface TestConnectionUseCase {
    SqlModels.Secrets loadSecrets(String connectionId);
    Map<String, Object> testDraft(Map<String, Object> draft, SqlModels.Secrets secrets) throws Exception;
    Map<String, Object> testSaved(String connectionId) throws Exception;
}
