package ponto.tools.shared.adapter.in.web;

import java.net.URI;

/**
 * Request guard for the local HTTP client server. Rejects anything that does not
 * look like a loopback browser talking to this server:
 * <ul>
 *   <li>{@code Host} must be {@code 127.0.0.1} or {@code localhost} with the port</li>
 *   <li>{@code Origin} (when present) must be http on loopback with this port</li>
 *   <li>every {@code /api/*} request must carry the per-process token</li>
 * </ul>
 * The token alone is not enough (it is readable from the page source); the Host
 * check defeats cross-site prefetching, and the Origin check defeats cross-site
 * POST. This is defense in depth for a loopback server that can reach the
 * filesystem and arbitrary remote APIs.
 */
public final class SecurityGuard {

    private SecurityGuard() { }

    public record Verdict(boolean ok, String error) { }

    public static Verdict check(String host, String origin, String path, String sentToken,
                                String expectedToken, int boundPort) {
        if (host == null || !host.matches("127\\.0\\.0\\.1:" + boundPort + "|localhost:" + boundPort)) {
            return new Verdict(false, "Host inválido.");
        }
        if (origin != null && !origin.isBlank()) {
            try {
                URI o = new URI(origin);
                boolean ok = "http".equalsIgnoreCase(o.getScheme())
                        && ("127.0.0.1".equals(o.getHost()) || "localhost".equals(o.getHost()))
                        && (o.getPort() == -1 || o.getPort() == boundPort);
                if (!ok) return new Verdict(false, "Origem não permitida.");
            } catch (Exception e) {
                return new Verdict(false, "Origem inválida.");
            }
        }
        if (path != null && path.startsWith("/api/")) {
            if (sentToken == null || !constantTimeEquals(sentToken, expectedToken)) {
                return new Verdict(false, "Token ausente ou inválido. Recarregue a página.");
            }
        }
        return new Verdict(true, null);
    }

    private static boolean constantTimeEquals(String a, String b) {
        if (a == null || b == null) return false;
        byte[] x = a.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        byte[] y = b.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        if (x.length != y.length) return false;
        int diff = 0;
        for (int i = 0; i < x.length; i++) diff |= x[i] ^ y[i];
        return diff == 0;
    }
}
