package ponto.tools.sql.application.port.in;

import java.util.Map;

public interface ManageSqlRemoteSyncUseCase {
    String configPath();
    Map<String, Object> getConfig();
    boolean isConfigured(Map<String, Object> cfg);
    Map<String, Object> saveConfig(Map<String, Object> cfg) throws Exception;
    Map<String, Object> pull() throws Exception;
    Map<String, Object> push(Map<String, Object> connections) throws Exception;
}
