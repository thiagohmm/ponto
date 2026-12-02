package ponto.http;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Contract tests for {@link Keychain} using an in-memory fake, plus a smoke
 * check on the Linux adapter's availability probe (never touches the real
 * keychain).
 */
class KeychainTest {

    /** In-memory fake implementing the full contract. */
    static final class FakeKeychain implements Keychain {
        private final Map<String, String> store = new HashMap<>();
        boolean available = true;

        public boolean available() { return available; }

        public String get(String service, String account) {
            if (!available) return null;
            if (service == null || account == null) return null;
            return store.get(service + "|" + account);
        }

        public void put(String service, String account, String secret) {
            if (!available) throw new IllegalStateException("unavailable");
            if (service == null || service.isBlank() || account == null || account.isBlank())
                throw new IllegalArgumentException("bad service/account");
            if (secret == null || secret.isEmpty()) throw new IllegalArgumentException("empty secret");
            store.put(service + "|" + account, secret);
        }

        public void delete(String service, String account) {
            if (!available) throw new IllegalStateException("unavailable");
            store.remove(service + "|" + account);
        }

        int size() { return store.size(); }
    }

    @Test
    void roundTripStoreAndRead() {
        FakeKeychain k = new FakeKeychain();
        k.put(Keychain.SERVICE, "api_token", "s3cr3t");
        assertEquals("s3cr3t", k.get(Keychain.SERVICE, "api_token"));
    }

    @Test
    void getReturnsNullWhenAbsent() {
        FakeKeychain k = new FakeKeychain();
        assertNull(k.get(Keychain.SERVICE, "missing"));
    }

    @Test
    void putOverwritesExistingEntry() {
        FakeKeychain k = new FakeKeychain();
        k.put(Keychain.SERVICE, "a", "first");
        k.put(Keychain.SERVICE, "a", "second");
        assertEquals("second", k.get(Keychain.SERVICE, "a"));
    }

    @Test
    void deleteRemovesEntryAndIsIdempotent() {
        FakeKeychain k = new FakeKeychain();
        k.put(Keychain.SERVICE, "a", "v");
        k.delete(Keychain.SERVICE, "a");
        assertNull(k.get(Keychain.SERVICE, "a"));
        assertDoesNotThrow(() -> k.delete(Keychain.SERVICE, "a"));
    }

    @Test
    void blankServiceOrAccountRejected() {
        FakeKeychain k = new FakeKeychain();
        assertThrows(IllegalArgumentException.class, () -> k.put("", "a", "v"));
        assertThrows(IllegalArgumentException.class, () -> k.put("s", "  ", "v"));
        assertThrows(IllegalArgumentException.class, () -> k.put("s", "a", ""));
    }

    @Test
    void unavailableKeychainThrowsOnMutation() {
        FakeKeychain k = new FakeKeychain();
        k.available = false;
        assertFalse(k.available());
        assertNull(k.get(Keychain.SERVICE, "a"));
        assertThrows(IllegalStateException.class, () -> k.put(Keychain.SERVICE, "a", "v"));
        assertThrows(IllegalStateException.class, () -> k.delete(Keychain.SERVICE, "a"));
    }

    @Test
    void factoryResolvesAnAdapterForThisMachine() {
        // On Linux this probes for secret-tool; on Windows it returns the
        // documented unsupported fallback. Either way it must not be null.
        Keychain k = Keychain.defaultKeychain();
        assertNotNull(k);
        // available() must be a real boolean, never an exception
        k.available();
    }

    @Test
    void linuxAdapterReportsUnavailableWithoutHelper() {
        // Never call the real keychain: the class probe must not throw, and
        // on this machine it simply reports availability truthfully.
        if (System.getProperty("os.name", "").toLowerCase().contains("linux")) {
            KeychainLinux probe = new KeychainLinux();
            assertNotNull(probe);
            probe.available(); // must not throw
        }
    }
}
