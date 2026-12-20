package ponto.tools.http.application.port.in;

/** Inbound port registry for the local HTTP client. */
public interface HttpToolScope {
    SendHttpRequestUseCase sendHttpRequest();
    ImportCurlUseCase importCurl();
    ImportOpenApiUseCase importOpenApi();
    GetCollectionQuery getCollection();
    SaveCollectionUseCase saveCollection();
    ManageRemoteSyncUseCase manageRemoteSync();
    ManageOAuth2UseCase manageOAuth2();
    ManageKeychainSecretUseCase manageKeychainSecret();
    ManageKeepScreenOnUseCase manageKeepScreenOn();
    RunCollectionUseCase runCollection();
    ManageMonitorsUseCase manageMonitors();
    RunMonitorUseCase runMonitor();
}
