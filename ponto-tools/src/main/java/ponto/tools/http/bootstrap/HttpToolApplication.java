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
    private final MonitorEngine monitors;

    public HttpToolApplication(CollectionStorePort collectionStore, RemoteSyncPort remoteSync,
                               String windowsHost, SystemAwakePort keepScreenOn,
                               long defaultMaxBytes, SecretStorePort keychain, OAuth2Port oauth) {
        this(collectionStore, remoteSync, windowsHost, keepScreenOn, defaultMaxBytes, keychain, oauth,
                MonitorStore.defaultStore());
    }

    public HttpToolApplication(CollectionStorePort collectionStore, RemoteSyncPort remoteSync,
                               String windowsHost, SystemAwakePort keepScreenOn,
                               long defaultMaxBytes, SecretStorePort keychain, OAuth2Port oauth,
                               MonitorStorePort monitorStore) {
        SecretStorePort ks = keychain == null ? KeychainFactory.defaultKeychain() : keychain;
        OAuth2Port oa = oauth == null ? new OAuth2Flow(ks) : oauth;
        JsonPort json = new ponto.tools.http.adapter.out.serde.JacksonJson();
        this.manageKeychainSecret = new KeychainSecretInteractor(ks);
        this.sendHttpRequest = new SendHttpRequestInteractor(new HttpExecutor(), oa, manageKeychainSecret, windowsHost, defaultMaxBytes, json);
        this.importCurl = new ImportCurlInteractor();
        this.importOpenApi = new ImportOpenApiInteractor(new OpenApiImporter());
        this.collection = new CollectionInteractor(collectionStore);
        this.runCollection = new CollectionRunnerInteractor(collectionStore, this.sendHttpRequest, manageKeychainSecret, json);
        this.manageRemoteSync = new RemoteSyncInteractor(remoteSync);
        this.manageOAuth2 = new OAuth2Interactor(oa);
        this.manageKeepScreenOn = new KeepScreenOnInteractor(keepScreenOn);
        // The engine is created here but only started by the bootstrap (HttpTool)
        // so tests can build the application without touching the real scheduler.
        this.monitors = new MonitorEngine(monitorStore, collectionStore, this.sendHttpRequest, json,
                MonitorEngine.Settings.fromEnv());
    }

    /** Starts the availability-monitor scheduler (idempotent). */
    public void startMonitors() {
        monitors.start();
    }

    /** Graceful shutdown of the monitor scheduler (idempotent). */
    public void stopMonitors() {
        monitors.close();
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
    @Override public ManageMonitorsUseCase manageMonitors() { return monitors; }
    @Override public GetMonitorsQuery getMonitors() { return monitors; }
}
