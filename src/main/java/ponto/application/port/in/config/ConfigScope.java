package ponto.application.port.in.config;

/** Inbound ports for the config & health context. */
public interface ConfigScope {
    GetConfigQuery getConfig();
    UpdateConfigUseCase updateConfig();
    GetHealthQuery getHealth();
}
