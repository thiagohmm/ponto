package ponto.tools.http.application.port.out;

import ponto.tools.http.domain.HttpModels;
import java.util.List;
import java.util.Map;

public interface RemoteSyncPort {
    String configPathString();
    HttpModels.RemoteConfig loadConfig();
    HttpModels.RemoteConfig saveConfig(HttpModels.RemoteConfig cfg) throws Exception;
    boolean configured(HttpModels.RemoteConfig cfg);
    Map<String, Object> pull(HttpModels.RemoteConfig cfg) throws Exception;
    Map<String, Object> push(HttpModels.RemoteConfig cfg, Map<String, Object> collection) throws Exception;
    List<Map<String, Object>> companies(HttpModels.RemoteConfig cfg) throws Exception;

    /** Estado da última tentativa de sincronização (nunca bloqueia). */
    HttpModels.SyncState syncState();
}
