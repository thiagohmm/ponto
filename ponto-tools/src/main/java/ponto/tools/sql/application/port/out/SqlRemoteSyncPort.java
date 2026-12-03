package ponto.tools.sql.application.port.out;

import java.util.Map;

public interface SqlRemoteSyncPort {
    String configPathString();
    Map<String, Object> loadConfig();
    Map<String, Object> saveConfig(Map<String, Object> cfg) throws Exception;
    boolean configured(Map<String, Object> cfg);
    Map<String, Object> pull(Map<String, Object> cfg) throws Exception;
    Map<String, Object> push(Map<String, Object> cfg, Map<String, Object> connections) throws Exception;
}
