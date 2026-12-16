package ponto.tools.http.application.port.in;

import ponto.tools.http.domain.HttpModels;
import java.util.Map;

public interface ManageRemoteSyncUseCase {
    String configPath();
    HttpModels.RemoteConfig getConfig();
    boolean isConfigured(HttpModels.RemoteConfig cfg);
    HttpModels.RemoteConfig saveConfig(HttpModels.RemoteConfig cfg) throws Exception;
    Map<String, Object> pull() throws Exception;
    Map<String, Object> push(Map<String, Object> collection) throws Exception;

    /** Agenda um push em background (com coalescing e backoff). */
    void schedulePush(Map<String, Object> collection);

    /** Estado da última sincronização (para a UI). */
    HttpModels.SyncState syncState();
}
