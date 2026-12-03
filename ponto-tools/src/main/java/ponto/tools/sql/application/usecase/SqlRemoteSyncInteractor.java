package ponto.tools.sql.application.usecase;

import ponto.tools.sql.application.port.in.ManageSqlRemoteSyncUseCase;
import ponto.tools.sql.application.port.out.SqlRemoteSyncPort;

import java.util.Map;

public final class SqlRemoteSyncInteractor implements ManageSqlRemoteSyncUseCase {
    private final SqlRemoteSyncPort remote;
    public SqlRemoteSyncInteractor(SqlRemoteSyncPort remote) { this.remote = remote; }
    @Override public String configPath() { return remote.configPathString(); }
    @Override public Map<String, Object> getConfig() { return remote.loadConfig(); }
    @Override public boolean isConfigured(Map<String, Object> cfg) { return remote.configured(cfg); }
    @Override public Map<String, Object> saveConfig(Map<String, Object> cfg) throws Exception { return remote.saveConfig(cfg); }
    @Override public Map<String, Object> pull() throws Exception { return remote.pull(remote.loadConfig()); }
    @Override public Map<String, Object> push(Map<String, Object> connections) throws Exception { return remote.push(remote.loadConfig(), connections); }
}
