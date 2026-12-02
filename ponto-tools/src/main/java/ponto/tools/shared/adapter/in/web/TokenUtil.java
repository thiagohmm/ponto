package ponto.tools.shared.adapter.in.web;

import java.security.SecureRandom;
import java.util.Base64;

/**
 * Random per-process token. The UI is served with the token embedded in the page
 * (never sent as a parameter or cookie); every {@code /api/*} call must present
 * it in the {@code X-Ponto-Token} header. A request from another process or
 * browser that cannot see the page cannot obtain it.
 */
public final class TokenUtil {

    private TokenUtil() { }

    public static String generate() {
        byte[] raw = new byte[32];
        new SecureRandom().nextBytes(raw);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
    }

    public static boolean isValid(String token) {
        return token != null && token.matches("[A-Za-z0-9_-]{40,60}");
    }
}
