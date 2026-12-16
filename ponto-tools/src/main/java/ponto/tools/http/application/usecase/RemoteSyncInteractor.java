package ponto.tools.http.application.usecase;

import ponto.tools.http.application.port.in.ManageRemoteSyncUseCase;
import ponto.tools.http.application.port.out.RemoteSyncPort;
import ponto.tools.http.domain.HttpModels;

import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Sync com o servidor remoto. As chamadas {@link #pull()}/{@link #push(Map)}
 * são síncronas (usadas pelos endpoints explícitos) e podem lançar quando o
 * servidor está fora; as versões {@code schedule*} rodam em background com
 * coalescing e backoff (5s → 60s) para que a UI e o boot nunca esperem rede.
 */
public final class RemoteSyncInteractor implements ManageRemoteSyncUseCase {

    static final long BACKOFF_INITIAL_SECONDS = 5;
    static final long BACKOFF_MAX_SECONDS = 60;

    private final RemoteSyncPort remote;
    private final ScheduledExecutorService executor;
    private final AtomicReference<Map<String, Object>> pendingPush = new AtomicReference<>();
    private volatile long backoffSeconds = BACKOFF_INITIAL_SECONDS;
    private volatile boolean pushScheduled;

    public RemoteSyncInteractor(RemoteSyncPort remote) {
        this(remote, defaultExecutor());
    }

    RemoteSyncInteractor(RemoteSyncPort remote, ScheduledExecutorService executor) {
        this.remote = remote;
        this.executor = executor;
    }

    private static ScheduledExecutorService defaultExecutor() {
        ThreadFactory tf = r -> {
            Thread t = new Thread(r, "remote-sync");
            t.setDaemon(true);
            return t;
        };
        return Executors.newSingleThreadScheduledExecutor(tf);
    }

    @Override public String configPath() { return remote.configPathString(); }
    @Override public HttpModels.RemoteConfig getConfig() { return remote.loadConfig(); }
    @Override public boolean isConfigured(HttpModels.RemoteConfig cfg) { return remote.configured(cfg); }
    @Override public HttpModels.RemoteConfig saveConfig(HttpModels.RemoteConfig cfg) throws Exception { return remote.saveConfig(cfg); }
    @Override public Map<String, Object> pull() throws Exception { return remote.pull(remote.loadConfig()); }
    @Override public Map<String, Object> push(Map<String, Object> collection) throws Exception {
        Map<String, Object> out = remote.push(remote.loadConfig(), collection);
        backoffSeconds = BACKOFF_INITIAL_SECONDS;
        return out;
    }

    @Override public HttpModels.SyncState syncState() {
        HttpModels.SyncState s = remote.syncState();
        // Expose the retry backoff so the UI can say "tentando de novo em Ns".
        if (s.ok() || s.retryInSeconds() > 0) return s;
        return new HttpModels.SyncState(s.ok(), s.at(), s.error(), s.running(), (int) backoffSeconds);
    }

    @Override
    public void schedulePush(Map<String, Object> collection) {
        if (collection == null) return;
        if (!remote.configured(remote.loadConfig())) return;
        pendingPush.set(collection);
        synchronized (this) {
            if (pushScheduled) return;
            pushScheduled = true;
        }
        executor.submit(this::drainPush);
    }

    private void drainPush() {
        Map<String, Object> next;
        synchronized (this) {
            pushScheduled = false;
        }
        while ((next = pendingPush.getAndSet(null)) != null) {
            try {
                remote.push(remote.loadConfig(), next);
                backoffSeconds = BACKOFF_INITIAL_SECONDS;
            } catch (Exception e) {
                // Keep the newest snapshot and retry with backoff; the local copy is already saved.
                pendingPush.compareAndSet(null, next);
                backoffSeconds = Math.min(BACKOFF_MAX_SECONDS, Math.max(BACKOFF_INITIAL_SECONDS, backoffSeconds * 2));
                System.err.println("Aviso: push remoto falhou (" + message(e)
                        + ") — tentando de novo em " + backoffSeconds + "s.");
                retryLater();
                return;
            }
        }
    }

    private void retryLater() {
        synchronized (this) {
            if (pushScheduled) return;
            pushScheduled = true;
        }
        executor.schedule(this::drainPush, backoffSeconds, TimeUnit.SECONDS);
    }

    private static String message(Exception e) {
        String m = e.getMessage();
        if (m == null || m.isBlank()) return e.getClass().getSimpleName();
        return m.length() > 200 ? m.substring(0, 200) + "…" : m;
    }
}
