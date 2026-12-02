package ponto.tools.shared.adapter.out.keychain;

import ponto.tools.shared.application.port.out.SecretStorePort;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * macOS adapter backed by the {@code security} command (SecretStorePort Access).
 *
 * <pre>
 *   security find-generic-password -s <service> -a <account> -w   # read
 *   security add-generic-password -s <service> -a <account> -w <pw> -U  # write/update
 *   security delete-generic-password -s <service> -a <account>     # delete
 * </pre>
 *
 * <p>Limitation: {@code security} has no stdin option, so the secret is passed
 * as a process argument. On a single-user Mac that is visible to the user
 * running the tool and nobody else; it never hits disk or the network.
 * Linux/Windows use {@code secret-tool}/JNA respectively with no such
 * exposure.
 */
public final class KeychainMac implements SecretStorePort {

    private static final int TIMEOUT_SECONDS = 15;

    @Override
    public boolean available() {
        return KeychainFactory.which("security") != null;
    }

    @Override
    public String get(String service, String account) {
        if (!available() || blank(service) || blank(account)) return null;
        List<String> cmd = List.of(
                "security", "find-generic-password",
                "-s", service, "-a", account, "-w");
        ProcessResult r = run(cmd, null);
        if (r.code() != 0) return null;
        String out = r.stdout().stripTrailing();
        return out.isEmpty() ? null : out;
    }

    @Override
    public void put(String service, String account, String secret) {
        if (!available()) throw new IllegalStateException("SecretStorePort não disponível neste macOS.");
        if (blank(service) || blank(account)) throw new IllegalArgumentException("Service e account são obrigatórios.");
        if (secret == null || secret.isEmpty()) throw new IllegalArgumentException("Secret vazio.");
        List<String> cmd = new ArrayList<>(List.of(
                "security", "add-generic-password",
                "-s", service, "-a", account,
                "-w", secret, "-U"));
        ProcessResult r = run(cmd, null);
        if (r.code() != 0) throw new IllegalStateException("Falha ao gravar no keychain: " + r.stderr().trim());
    }

    @Override
    public void delete(String service, String account) {
        if (!available() || blank(service) || blank(account)) return;
        ProcessResult r = run(List.of(
                "security", "delete-generic-password",
                "-s", service, "-a", account), null);
        // exit 44 = entry not found — delete is idempotent.
        if (r.code() != 0 && !isNotFound(r.stderr())) {
            throw new IllegalStateException("Falha ao apagar do keychain: " + r.stderr().trim());
        }
    }

    private static boolean isNotFound(String stderr) {
        String s = stderr == null ? "" : stderr.toLowerCase();
        return s.contains("could not be found") || s.contains("unable to find")
                || s.contains("not found") || s.contains("44");
    }

    static boolean blank(String s) { return s == null || s.isBlank(); }

    /** Runs a command with an optional stdin body. Never throws. */
    static ProcessResult run(List<String> cmd, String stdin) {
        try {
            ProcessBuilder pb = new ProcessBuilder(cmd);
            pb.redirectErrorStream(false);
            Process p = pb.start();
            if (stdin != null) {
                p.getOutputStream().write(stdin.getBytes(StandardCharsets.UTF_8));
                p.getOutputStream().close();
            }
            String out;
            try (var in = p.getInputStream()) { out = new String(in.readAllBytes(), StandardCharsets.UTF_8); }
            String err;
            try (var in = p.getErrorStream()) { err = new String(in.readAllBytes(), StandardCharsets.UTF_8); }
            boolean done = p.waitFor(TIMEOUT_SECONDS, TimeUnit.SECONDS);
            if (!done) {
                p.destroyForcibly();
                return new ProcessResult(-1, "", "timeout");
            }
            return new ProcessResult(p.exitValue(), out, err);
        } catch (IOException | InterruptedException e) {
            if (e instanceof InterruptedException) Thread.currentThread().interrupt();
            return new ProcessResult(-1, "", e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
        }
    }

    record ProcessResult(int code, String stdout, String stderr) { }
}
