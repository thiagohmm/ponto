package ponto.tools.http.bootstrap;

import ponto.tools.http.adapter.out.http.HttpExecutor;
import ponto.tools.http.adapter.out.http.OAuth2Flow;
import ponto.tools.http.adapter.out.http.RemoteSync;
import ponto.tools.http.adapter.out.os.KeepScreenOn;
import ponto.tools.http.adapter.out.parser.OpenApiImporter;
import ponto.tools.http.adapter.out.storage.CollectionStore;
import ponto.tools.http.adapter.out.storage.MonitorStore;
import ponto.tools.http.application.port.in.*;
import ponto.tools.http.application.port.out.*;
import ponto.tools.http.application.usecase.*;
import ponto.tools.http.application.usecase.monitoring.MonitorRequestRunner;
import ponto.tools.http.application.usecase.monitoring.MonitorSchedulerInteractor;
import ponto.tools.shared.adapter.out.keychain.KeychainFactory;
import ponto.tools.shared.application.port.out.SecretStorePort;

/** Composition Root for the local HTTP client. */
public final class HttpToolApplication implements HttpToolScope {
    private final SendHttpRequestUseCase sendHttpRequest;
    private final ImportCurlUseCase importCurl;
    private final ImportOpenApiUseCase importOpenApi;
    private final CollectionInteractor collection;
    private final ManageRemoteSyncUseCase manageRemoteSync;
    private final ManageOAuth2UseCase manageOAuth2;
    private final ManageKeychainSecretUseCase manageKeychainSecret;
    private final ManageKeepScreenOnUseCase manageKeepScreenOn;
    private final RunCollectionUseCase runCollection;
    private final MonitorSchedulerInteractor scheduler;
    private final ManageMonitorsUseCase manageMonitors;
    private final RunMonitorUseCase runMonitor;

    public HttpToolApplication(CollectionStorePort collectionStore, RemoteSyncPort remoteSync,
                               String windowsHost, SystemAwakePort keepScreenOn,
                               long defaultMaxBytes, SecretStorePort keychain, OAuth2Port oauth) {
        SecretStorePort ks = keychain == null ? KeychainFactory.defaultKeychain() : keychain;
        OAuth2Port oa = oauth == null ? new OAuth2Flow(ks) : oauth;
        JsonPort json = new ponto.tools.http.adapter.out.serde.JacksonJson();
        this.manageKeychainSecret = new KeychainSecretInteractor(ks);
        this.sendHttpRequest = new SendHttpRequestInteractor(new HttpExecutor(), oa, manageKeychainSecret, windowsHost, defaultMaxBytes, json);
        this.importCurl = new ImportCurlInteractor();
        this.importOpenApi = new ImportOpenApiInteractor(new OpenApiImporter());
        this.collection = new CollectionInteractor(collectionStore);
        this.runCollection = new CollectionRunnerInteractor(collectionStore, this.sendHttpRequest, manageKeychainSecret, json);
        MonitorStore monitorStore = new MonitorStore(MonitorStore.defaultPath());
        this.scheduler = new MonitorSchedulerInteractor(
                monitorStore,
                new MonitorRequestRunner(collectionStore, this.sendHttpRequest, json),
                this.sendHttpRequest);
        this.manageMonitors = this.scheduler;
        this.runMonitor = this.scheduler;
        this.manageRemoteSync = new RemoteSyncInteractor(remoteSync);
        this.manageOAuth2 = new OAuth2Interactor(oa);
        this.manageKeepScreenOn = new KeepScreenOnInteractor(keepScreenOn);
    }

    @Override public SendHttpRequestUseCase sendHttpRequest() { return sendHttpRequest; }
    @Override public ImportCurlUseCase importCurl() { return importCurl; }
    @Override public ImportOpenApiUseCase importOpenApi() { return importOpenApi; }
    @Override public GetCollectionQuery getCollection() { return collection; }
    @Override public SaveCollectionUseCase saveCollection() { return collection; }
    @Override public ManageRemoteSyncUseCase manageRemoteSync() { return manageRemoteSync; }
    @Override public ManageOAuth2UseCase manageOAuth2() { return manageOAuth2; }
    @Override public ManageKeychainSecretUseCase manageKeychainSecret() { return manageKeychainSecret; }
    @Override public ManageKeepScreenOnUseCase manageKeepScreenOn() { return manageKeepScreenOn; }
    @Override public RunCollectionUseCase runCollection() { return runCollection; }
    @Override public ManageMonitorsUseCase manageMonitors() { return manageMonitors; }
    @Override public RunMonitorUseCase runMonitor() { return runMonitor; }

    /** Exposes the scheduler so the bootstrap can start/stop it with the server. */
    public MonitorSchedulerInteractor scheduler() { return scheduler; }
}
