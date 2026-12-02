package ponto.adapter.in.web;

import java.net.InetAddress;
import java.util.ArrayList;
import java.util.List;

/**
 * Proxy headers are honored only from trusted peers. Loopback is always trusted
 * (a local reverse proxy is the expected deployment shape); anything else has to
 * be listed in {@code PONTO_TRUSTED_PROXIES} (comma-separated, exact IP or CIDR).
 * An untrusted peer's X-Forwarded-* is ignored, so the client IP and the
 * connection scheme can not be spoofed.
 */
final class TrustedProxy {

    private final List<InetAddress> exact = new ArrayList<>();
    private final List<Network> cidr = new ArrayList<>();

    private record Network(InetAddress network, int bits) { }

    private TrustedProxy(List<InetAddress> exact, List<Network> cidr) {
        this.exact.addAll(exact);
        this.cidr.addAll(cidr);
    }

    static TrustedProxy fromEnv() {
        String raw = System.getenv("PONTO_TRUSTED_PROXIES");
        List<String> specs = raw == null || raw.isBlank()
                ? List.of("127.0.0.0/8", "::1")
                : List.of(raw.split(",")).stream().map(String::trim).filter(s -> !s.isEmpty()).toList();
        List<InetAddress> exact = new ArrayList<>();
        List<Network> cidr = new ArrayList<>();
        for (String spec : specs) {
            String head = spec.contains("/") ? spec.substring(0, spec.indexOf('/')) : spec;
            try {
                if (spec.contains("/")) {
                    int bits = Integer.parseInt(spec.substring(spec.indexOf('/') + 1).trim());
                    cidr.add(new Network(InetAddress.getByName(head), bits));
                } else {
                    exact.add(InetAddress.getByName(spec));
                }
            } catch (Exception e) {
                // A malformed spec is ignored rather than trusted by accident.
            }
        }
        return new TrustedProxy(exact, cidr);
    }

    /** Loopback only, for tests and explicit construction. */
    static TrustedProxy loopback() {
        return fromSpecs(List.of("127.0.0.0/8", "::1"));
    }

    static TrustedProxy fromSpecs(List<String> specs) {
        List<InetAddress> exact = new ArrayList<>();
        List<Network> cidr = new ArrayList<>();
        for (String spec : specs) {
            String head = spec.contains("/") ? spec.substring(0, spec.indexOf('/')) : spec;
            try {
                if (spec.contains("/")) {
                    int bits = Integer.parseInt(spec.substring(spec.indexOf('/') + 1).trim());
                    cidr.add(new Network(InetAddress.getByName(head), bits));
                } else {
                    exact.add(InetAddress.getByName(spec));
                }
            } catch (Exception e) {
                // ignored: a malformed spec must not become a trust decision
            }
        }
        return new TrustedProxy(exact, cidr);
    }

    boolean allows(String peer) {
        if (peer == null || peer.isBlank()) return false;
        try {
            byte[] p = normalize(InetAddress.getByName(peer));
            for (InetAddress a : exact) {
                if (java.util.Arrays.equals(normalize(a), p)) return true;
            }
            for (Network n : cidr) {
                byte[] net = normalize(n.network);
                if (net.length != p.length) continue;
                int fullBytes = n.bits() / 8;
                for (int i = 0; i < fullBytes; i++) {
                    if ((net[i] & p[i]) != net[i]) return false;
                }
                int rem = n.bits() % 8;
                if (rem > 0) {
                    int mask = 0xFF << (8 - rem);
                    if ((net[fullBytes] & p[fullBytes]) != (net[fullBytes] & mask)) return false;
                }
                return true;
            }
        } catch (Exception e) {
            return false;
        }
        return false;
    }

    /** Collapse IPv4-mapped IPv6 addresses to their IPv4 form for comparison. */
    private static byte[] normalize(InetAddress a) throws java.net.UnknownHostException {
        byte[] b = a.getAddress();
        if (b.length == 16
                && b[0] == 0 && b[1] == 0 && b[2] == 0 && b[3] == 0
                && b[4] == 0 && b[5] == 0 && b[6] == 0 && b[7] == 0
                && b[8] == 0 && b[9] == 0 && b[10] == 0 && b[11] == 0
                && b[12] == 0 && b[13] == 0 && b[14] == -1 && b[15] == -1) {
            return java.util.Arrays.copyOfRange(b, 12, 16);
        }
        return b;
    }
}
