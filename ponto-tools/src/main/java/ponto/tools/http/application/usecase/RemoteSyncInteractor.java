package ponto.tools.http.application.usecase;

import ponto.tools.http.application.port.in.ManageRemoteSyncUseCase;
import ponto.tools.http.application.port.out.RemoteSyncPort;
import ponto.tools.http.domain.HttpModels;

import java.util.Map;

public final class RemoteSyncInteractor implements ManageRemoteSyncUseCase {
    private final RemoteSyncPort remote;
    public RemoteSyncInteractor(RemoteSyncPort remote) { this.remote = remote; }
    @Override public String configPath() { return remote.configPathString(); }
    @Override public HttpModels.RemoteConfig getConfig() { return remote.loadConfig(); }
    @Override public boolean isConfigured(HttpModels.RemoteConfig cfg) { return remote.configured(cfg); }
    @Override public HttpModels.RemoteConfig saveConfig(HttpModels.RemoteConfig cfg) throws Exception { return remote.saveConfig(cfg); }
    @Override public Map<String, Object> pull() throws Exception { return remote.pull(remote.loadConfig()); }
    @Override public Map<String, Object> push(Map<String, Object> collection) throws Exception { return remote.push(remote.loadConfig(), collection); }
}
