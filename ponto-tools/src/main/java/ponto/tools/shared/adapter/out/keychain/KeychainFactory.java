package ponto.tools.shared.adapter.out.keychain;

import ponto.tools.shared.application.port.out.SecretStorePort;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Picks the right {@link SecretStorePort} adapter for the host OS.
 */
public final class KeychainFactory {

    private KeychainFactory() { }

    public static SecretStorePort defaultKeychain() {
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        if (os.contains("win")) {
            // Credential Manager via JNA — read-back is only possible that way;
            // cmdkey cannot read. Enabled when JNA is present (declared in pom).
            try {
                SecretStorePort w = KeychainWindows.create();
                if (w != null) return w;
            } catch (Throwable ignored) {
                // JNA absent — fall through to documented fallback.
            }
            return new KeychainUnsupported("Windows Credential Manager requer JNA. Instale o jar com JNA ou use macOS/Linux.");
        }
        if (os.contains("mac")) {
            return new KeychainMac();
        }
        // Linux and friends
        return new KeychainLinux();
    }

    /** Locate a command on PATH. Returns the full path, or null when absent. */
    public static String which(String name) {
        try {
            List<String> path = new ArrayList<>();
            String env = System.getenv("PATH");
            if (env != null) {
                for (String d : env.split(java.util.regex.Pattern.quote(java.io.File.pathSeparator))) {
                    if (!d.isBlank()) path.add(d);
                }
            }
            // Windows PATHEXT
            List<String> exts = new ArrayList<>(List.of(""));
            String pathext = System.getenv("PATHEXT");
            if (pathext != null) {
                for (String e : pathext.split(";")) exts.add(e.trim().toLowerCase());
            }
            for (String d : path) {
                Path p = Path.of(d).resolve(name);
                if (Files.isRegularFile(p) && (Files.isExecutable(p) || !isExecutableCheckApplicable())) return p.toString();
                for (String e : exts) {
                    Path pe = Path.of(d).resolve(name + e);
                    if (Files.isRegularFile(pe)) return pe.toString();
                }
            }
        } catch (Exception ignored) { }
        return null;
    }

    private static boolean isExecutableCheckApplicable() {
        // On Windows, executable check is unreliable; accept any regular file.
        return !System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
    }

    /** Clear fallback: keychain unavailable with an explicit reason. */
    public static final class KeychainUnsupported implements SecretStorePort {
        private final String reason;
        KeychainUnsupported(String reason) { this.reason = reason; }
        public boolean available() { return false; }
        public String get(String service, String account) { return null; }
        public void put(String service, String account, String secret) {
            throw new IllegalStateException(reason);
        }
        public void delete(String service, String account) {
            throw new IllegalStateException(reason);
        }
    }
}
