package ponto.tools.http.adapter.out.http;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import ponto.tools.http.domain.HttpModels;

import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * A unreachable Ponto server must degrade into recorded state, never into a
 * hanging or half-active sync.
 */
class RemoteSyncStateTest {

    private static RemoteSync sync(Path dir) {
        return new RemoteSync(dir);
    }

    @Test
    void failedPullRecordsErrorAndLeavesNoRunningFlag(@TempDir Path dir) {
        RemoteSync remote = sync(dir);
        HttpModels.RemoteConfig cfg = new HttpModels.RemoteConfig(
                "http://127.0.0.1:1", "u", "p", 1, true);

        assertThrows(Exception.class, () -> remote.pull(cfg));

        HttpModels.SyncState state = remote.syncState();
        assertFalse(state.ok());
        assertFalse(state.running(), "sync não pode ficar marcada como em execução após falhar");
        assertNotNull(state.error());
        assertNotNull(state.at());
    }

    @Test
    void failedPushRecordsErrorAndLeavesNoRunningFlag(@TempDir Path dir) {
        RemoteSync remote = sync(dir);
        HttpModels.RemoteConfig cfg = new HttpModels.RemoteConfig(
                "http://127.0.0.1:1", "u", "p", 1, true);

        assertThrows(Exception.class, () -> remote.push(cfg, Map.of("items", java.util.List.of())));

        HttpModels.SyncState state = remote.syncState();
        assertFalse(state.ok());
        assertFalse(state.running());
        assertNotNull(state.error());
    }

    @Test
    void startsIdleWithoutLastError(@TempDir Path dir) {
        assertEquals(HttpModels.SyncState.IDLE, sync(dir).syncState());
    }

    @Test
    void usesShortTimeouts() {
        assertEquals(java.time.Duration.ofSeconds(3), RemoteSync.CONNECT_TIMEOUT);
        assertEquals(java.time.Duration.ofSeconds(10), RemoteSync.REQUEST_TIMEOUT);
    }
}