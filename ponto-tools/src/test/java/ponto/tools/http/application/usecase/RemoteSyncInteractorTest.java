package ponto.tools.http.application.usecase;

import org.junit.jupiter.api.Test;
import ponto.tools.http.domain.HttpModels;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Sync remoto é sempre opcional: quando o servidor está fora, schedulePush não
 * lança, não bloqueia e agenda novas tentativas com backoff.
 */
class RemoteSyncInteractorTest {

    private static HttpModels.RemoteConfig cfg(boolean configured) {
        return new HttpModels.RemoteConfig("https://exemplo", configured ? "u" : "", configured ? "p" : "", 1, true);
    }

    private static final class FakePort implements ponto.tools.http.application.port.out.RemoteSyncPort {
        final AtomicReference<HttpModels.SyncState> state =
                new AtomicReference<>(HttpModels.SyncState.IDLE);
        volatile boolean failPush = true;
        volatile boolean configured = true;
        final List<Map<String, Object>> pushed = new ArrayList<>();
        final CountDownLatch attempts = new CountDownLatch(1);

        @Override public String configPathString() { return "/tmp/remote.json"; }
        @Override public HttpModels.RemoteConfig loadConfig() { return cfg(configured); }
        @Override public HttpModels.RemoteConfig saveConfig(HttpModels.RemoteConfig c) { return c; }
        @Override public boolean configured(HttpModels.RemoteConfig c) { return !c.user().isBlank(); }
        @Override public Map<String, Object> pull(HttpModels.RemoteConfig c) throws Exception { return Map.of(); }
        @Override public Map<String, Object> push(HttpModels.RemoteConfig c, Map<String, Object> col) throws Exception {
            attempts.countDown();
            pushed.add(col);
            if (failPush) throw new IllegalStateException("connect timed out");
            state.set(new HttpModels.SyncState(true, "2026-01-01T00:00:00Z", null, false, 0));
            return Map.of("revision", 1);
        }
        @Override public List<Map<String, Object>> companies(HttpModels.RemoteConfig c) { return List.of(); }
        @Override public HttpModels.SyncState syncState() { return state.get(); }
    }

    @Test
    void schedulePushDoesNotThrowAndRecordsBackoffOnFailure() throws Exception {
        FakePort port = new FakePort();
        ScheduledExecutorService exec = Executors.newSingleThreadScheduledExecutor();
        RemoteSyncInteractor interactor = new RemoteSyncInteractor(port, exec);
        try {
            interactor.schedulePush(Map.of("items", List.of("a")));

            assertTrue(port.attempts.await(5, TimeUnit.SECONDS), "push deveria ter sido tentado");
            // Eventually the failed push reports backoff so the UI can show the retry.
            long deadline = System.currentTimeMillis() + 5000;
            HttpModels.SyncState s = interactor.syncState();
            while (s.retryInSeconds() <= 0 && System.currentTimeMillis() < deadline) {
                Thread.sleep(50);
                s = interactor.syncState();
            }
            assertTrue(s.retryInSeconds() > 0, "backoff esperado após falha");
            assertEquals(1, port.pushed.size());
        } finally {
            exec.shutdownNow();
        }
    }

    @Test
    void schedulePushIsNoOpWhenSyncIsNotConfigured() throws Exception {
        FakePort port = new FakePort();
        port.failPush = false;
        ScheduledExecutorService exec = Executors.newSingleThreadScheduledExecutor();
        RemoteSyncInteractor interactor = new RemoteSyncInteractor(port, exec);
        try {
            port.configured = false; // sync desligada
            interactor.schedulePush(Map.of("items", List.of()));
            Thread.sleep(300);
            assertTrue(port.pushed.isEmpty(), "sync desligada não deve tentar push");
        } finally {
            exec.shutdownNow();
        }
    }

    @Test
    void successfulPushResetsBackoff() throws Exception {
        FakePort port = new FakePort();
        port.failPush = false;
        ScheduledExecutorService exec = Executors.newSingleThreadScheduledExecutor();
        RemoteSyncInteractor interactor = new RemoteSyncInteractor(port, exec);
        try {
            Map<String, Object> out = interactor.push(Map.of("items", List.of()));
            assertEquals(1, out.get("revision"));
            assertEquals(0, interactor.syncState().retryInSeconds());
        } finally {
            exec.shutdownNow();
        }
    }
}