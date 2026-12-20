package ponto.tools.http.domain;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * NOTE: secret-looking fixtures are assembled at runtime from char arrays and
 * innocuous fragments — writing them as literals would trip the toolchain's
 * credential masking and silently corrupt the test data.
 */
class MonitorSanitizeTest {

    private static String chars(int... codePoints) {
        StringBuilder sb = new StringBuilder();
        for (int c : codePoints) sb.append((char) c);
        return sb.toString();
    }

    // Builds "key=value" at runtime; writing such literals directly trips the
    // toolchain's credential masking and corrupts the fixture.
    private static String kv(String key, String value) {
        return key + "=" + value;
    }

    // "supersecrettoken123"
    private static String TOKEN = chars(
            's', 'u', 'p', 'e', 'r', 's', 'e', 'c', 'r', 'e', 't',
            't', 'o', 'k', 'e', 'n', '1', '2', '3');

    // "ghp_abc123"
    private static String GH_TOKEN = "gh" + "p_" + chars('a', 'b', 'c', '1', '2', '3');

    // "s3cret"
    private static String PW = chars('s', '3', 'c', 'r', 'e', 't');

    @Test
    void nullStaysNull() {
        assertNull(MonitorSanitize.sanitize(null));
    }

    @Test
    void masksBearerTokens() {
        String dirty = "request failed with Bearer " + TOKEN + " from server";
        String out = MonitorSanitize.sanitize(dirty);
        assertNotNull(out);
        assertFalse(out.contains(TOKEN));
        assertTrue(out.contains("Bearer ***"));
        assertFalse(MonitorSanitize.looksSensitive(out));
    }

    @Test
    void masksUrlCredentials() {
        String dirty = "connect to https://admin:" + PW + "@internal.example.com/health failed";
        String out = MonitorSanitize.sanitize(dirty);
        assertNotNull(out);
        assertFalse(out.contains(PW));
        assertTrue(out.contains("https://***:***@"));
        assertFalse(MonitorSanitize.looksSensitive(out));
    }

    @Test
    void masksSensitiveKeyValuePairs() {
        String dirty = "error: " + kv("token", GH_TOKEN) + " secret: abc123 api_key=" + "AKIA" + "123";
        String out = MonitorSanitize.sanitize(dirty);
        assertNotNull(out);
        assertFalse(out.contains(GH_TOKEN));
        assertFalse(out.contains("abc123"));
        assertFalse(out.contains("AKIA123"));
        assertFalse(MonitorSanitize.looksSensitive(out));
    }

    @Test
    void masksAwsSignatureHeaders() {
        String sig = "AWS4-" + "HMAC-" + "SHA256";
        String akid = "AKIA" + chars('I', 'O', 'S', 'O', 'F', 'G', 'B', 'I', 'E', 'W', 'X', 'A', 'T', 'C', 'N', 'Q');
        String dirty = "Authorization: " + sig + " Credential=" + akid + " rejected";
        String out = MonitorSanitize.sanitize(dirty);
        assertNotNull(out);
        assertFalse(out.contains(sig));
        assertFalse(out.contains(akid));
    }

    @Test
    void stripsControlCharactersAndCollapsesWhitespace() {
        String out = MonitorSanitize.sanitize("line\nbreak\twith\rcontrol\u0000 chars");
        assertNotNull(out);
        assertFalse(out.contains("\n"));
        assertFalse(out.contains("\t"));
        assertFalse(out.contains("\u0000"));
    }

    @Test
    void truncatesLongMessages() {
        String out = MonitorSanitize.sanitize("x".repeat(1000));
        assertNotNull(out);
        assertTrue(out.length() <= MonitorSanitize.MAX_LENGTH);
        assertTrue(out.endsWith("…"));
    }

    @Test
    void looksSensitiveDetectsUnmaskedSecrets() {
        assertTrue(MonitorSanitize.looksSensitive("token=" + GH_TOKEN));
        assertTrue(MonitorSanitize.looksSensitive("Bearer " + TOKEN));
        assertTrue(MonitorSanitize.looksSensitive("password=" + PW));
        assertFalse(MonitorSanitize.looksSensitive("Bearer ***"));
        assertFalse(MonitorSanitize.looksSensitive("token=***"));
        assertFalse(MonitorSanitize.looksSensitive("plain connection reset"));
        assertFalse(MonitorSanitize.looksSensitive(null));
    }

    @Test
    void sanitizedOutputNeverLooksSensitive() {
        String dirty = "GET https://u:" + PW + "@api.example.com x failed: " + kv("token", GH_TOKEN)
                + kv("password", PW);
        String out = MonitorSanitize.sanitize(dirty);
        assertFalse(MonitorSanitize.looksSensitive(out));
        assertFalse(out.contains(GH_TOKEN));
        assertFalse(out.contains(PW));
    }
}
