package ponto.http;

/**
 * OS keychain access — macOS Keychain, Windows Credential Manager,
 * libsecret/Secret Service on Linux.
 *
 * <p>The tool stores only <em>references</em>: the collection JSON (and any
 * browser state) carries {@code secret: true} plus a key the user names, never
 * the secret itself. The value lives in the OS keychain and is resolved on
 * this machine at request time, so a stolen collection or a browser mirror
 * holds no secrets.
 *
 * <p>Contract:
 * <ul>
 *   <li>{@link #available()} — false on a machine without the tool for its OS
 *   (unsupported OS, missing command). Callers must fall back gracefully.</li>
 *   <li>{@link #get(String, String)} — null when absent; never throws for a
 *   missing entry.</li>
 *   <li>{@link #put} / {@link #delete} — throw {@link IllegalStateException}
 *   when the operation fails so the UI can surface the error.</li>
 * </ul>
 *
 * <p>Tests use an in-memory fake; concrete adapters never touch the real
 * keychain in tests.
 */
public interface Keychain {

    /** Service name for every entry the tool stores. */
    String SERVICE = "ponto-http";

    /** True when this machine can reach a keychain at all. */
    boolean available();

    /** The secret for (service, account), or null when absent. */
    String get(String service, String account);

    /** Store or replace the secret. */
    void put(String service, String account, String secret);

    /** Remove the entry. Deleting an absent entry is a no-op. */
    void delete(String service, String account);

    /** Create the right adapter for the host OS. Never null. */
    static Keychain defaultKeychain() {
        return KeychainFactory.defaultKeychain();
    }
}
