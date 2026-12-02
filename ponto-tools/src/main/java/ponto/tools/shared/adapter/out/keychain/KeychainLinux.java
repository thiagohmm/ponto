package ponto.tools.shared.adapter.out.keychain;

import ponto.tools.shared.application.port.out.SecretStorePort;

import java.util.ArrayList;
import java.util.List;

/**
 * Linux adapter backed by {@code secret-tool} (Secret Service / libsecret).
 *
 * <pre>
 *   secret-tool store --label=<label> service <svc> account <acct>   # secret via stdin
 *   secret-tool lookup service <svc> account <acct>                 # read
 *   secret-tool clear service <svc> account <acct>                  # delete
 * </pre>
 *
 * <p>The secret travels through stdin, never through argv — it is invisible to
 * {@code ps}. Requires the {@code secret-tool} helper and a running Secret
 * Service (GNOME Keyring, KWallet, KeePassXC). When absent, {@link #available()}
 * returns false and callers fall back to a clear error.
 */
public final class KeychainLinux implements SecretStorePort {

    @Override
    public boolean available() {
        return KeychainFactory.which("secret-tool") != null;
    }

    @Override
    public String get(String service, String account) {
        if (!available() || KeychainMac.blank(service) || KeychainMac.blank(account)) return null;
        var r = KeychainMac.run(List.of(
                "secret-tool", "lookup",
                "service", service, "account", account), null);
        if (r.code() != 0) return null;
        String out = r.stdout().stripTrailing();
        return out.isEmpty() ? null : out;
    }

    @Override
    public void put(String service, String account, String secret) {
        if (!available()) throw new IllegalStateException("secret-tool não encontrado neste Linux.");
        if (KeychainMac.blank(service) || KeychainMac.blank(account))
            throw new IllegalArgumentException("Service e account são obrigatórios.");
        if (secret == null || secret.isEmpty()) throw new IllegalArgumentException("Secret vazio.");
        var r = KeychainMac.run(List.of(
                "secret-tool", "store",
                "--label=" + service,
                "service", service, "account", account), secret);
        if (r.code() != 0) throw new IllegalStateException("Falha ao gravar no keychain: " + r.stderr().trim());
    }

    @Override
    public void delete(String service, String account) {
        if (!available() || KeychainMac.blank(service) || KeychainMac.blank(account)) return;
        var r = KeychainMac.run(List.of(
                "secret-tool", "clear",
                "service", service, "account", account), null);
        // exit 0 = cleared (or absent). Anything else is a real failure.
        if (r.code() != 0) {
            throw new IllegalStateException("Falha ao apagar do keychain: " + r.stderr().trim());
        }
    }
}
