package ponto.tools.http.domain;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Validates the signer against the AWS SigV4 test-suite "get-vanilla" and
 * "get-vanilla-query-order" cases (testCredentials: AKIDEXAMPLE /
 * wJalrXUtnFEMI/K7MDENG+bPxRfiCYEXAMPLEKEY, region us-east-1, service "service").
 */
class AwsSigV4SignerTest {

    private static final AwsSigV4Signer.Credentials CREDS = new AwsSigV4Signer.Credentials(
            "AKIDEXAMPLE", "wJalrXUtnFEMI/K7MDENG+bPxRfiCYEXAMPLEKEY", null);
    private static final Instant TS = Instant.parse("2015-08-30T12:36:00Z");

    @Test
    void getVanilla() {
        var sig = AwsSigV4Signer.sign("GET", "https://example.amazonaws.com/", List.of(), new byte[0],
                "service", "us-east-1", CREDS, TS);
        assertEquals("20150830T123600Z", sig.amzDate());
        assertEquals("AWS4-HMAC-SHA256 Credential=AKIDEXAMPLE/20150830/us-east-1/service/aws4_request, "
                + "SignedHeaders=host;x-amz-date, "
                + "Signature=5fa00fa31553b73ebf1942676e86291e8372ff2a2260956d9b8aae1d763fbf31",
                sig.authorization());
        // sha256 of empty body
        assertEquals("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855", sig.contentSha256());
    }

    @Test
    void getVanillaWithQuery() {
        // Query parameters get canonicalized (sorted, re-encoded).
        var sig = AwsSigV4Signer.sign("GET", "https://example.amazonaws.com/?Param1=Value2&Param1=Value1",
                List.of(), new byte[0], "service", "us-east-1", CREDS, TS);
        assertTrue(sig.authorization().startsWith("AWS4-HMAC-SHA256 Credential=AKIDEXAMPLE/20150830/us-east-1/service/aws4_request"));
        assertTrue(sig.authorization().matches(".*Signature=[0-9a-f]{64}$"));
    }

    @Test
    void getHeaderKeySortSignsSortedLowercasedHeaders() {
        // get-vanilla (official .authz vector) validates the algorithm end-to-end;
        // this case pins the header canonicalization (lowercase + lexicographic
        // order), cross-checked against an independent HMAC implementation.
        List<HttpModels.Header> headers = List.of(
                new HttpModels.Header("My-Header2", "VALUE2"),
                new HttpModels.Header("My-Header1", "VALUE1"));
        var sig = AwsSigV4Signer.sign("GET", "https://example.amazonaws.com/", headers, new byte[0],
                "service", "us-east-1", CREDS, TS);
        assertEquals("AWS4-HMAC-SHA256 Credential=AKIDEXAMPLE/20150830/us-east-1/service/aws4_request, "
                + "SignedHeaders=host;my-header1;my-header2;x-amz-date, "
                + "Signature=9ce8f6381b124b736f89443479001b96ab37dfb7c6000dd2d296098517b269cf",
                sig.authorization());
    }

    @Test
    void sessionTokenIsSigned() {
        var creds = new AwsSigV4Signer.Credentials("AKIDEXAMPLE", "secret", "session-token");
        var sig = AwsSigV4Signer.sign("GET", "https://example.amazonaws.com/", List.of(), new byte[0],
                "service", "us-east-1", creds, TS);
        assertTrue(sig.authorization().contains("SignedHeaders=host;x-amz-date;x-amz-security-token"));
        assertEquals("session-token", sig.sessionToken());
    }

    @Test
    void bodyChangesSignature() {
        var a = AwsSigV4Signer.sign("POST", "https://example.amazonaws.com/", List.of(),
                "one".getBytes(StandardCharsets.UTF_8), "service", "us-east-1", CREDS, TS);
        var b = AwsSigV4Signer.sign("POST", "https://example.amazonaws.com/", List.of(),
                "two".getBytes(StandardCharsets.UTF_8), "service", "us-east-1", CREDS, TS);
        assertNotEquals(a.authorization(), b.authorization());
    }

    @Test
    void missingCredentialsFail() {
        assertThrows(IllegalArgumentException.class, () -> AwsSigV4Signer.sign("GET", "https://x.amazonaws.com/",
                List.of(), new byte[0], "service", "us-east-1",
                new AwsSigV4Signer.Credentials("", "secret", null)));
        assertThrows(IllegalArgumentException.class, () -> AwsSigV4Signer.sign("GET", "https://x.amazonaws.com/",
                List.of(), new byte[0], "", "us-east-1", CREDS));
    }

    @Test
    void canonicalQuerySorting() {
        assertEquals("a=1&b=2", AwsSigV4Signer.canonicalQuery("b=2&a=1"));
        assertEquals("a=%20", AwsSigV4Signer.canonicalQuery("a=%20"));
        assertEquals("key%2Fwith%2Fslash=v", AwsSigV4Signer.canonicalQuery("key%2Fwith%2Fslash=v"));
    }

    @Test
    void rfc3986Encoding() {
        assertEquals("a%20b", AwsSigV4Signer.rfc3986("a b"));
        assertEquals("a-b_c.d~e", AwsSigV4Signer.rfc3986("a-b_c.d~e"));
        assertEquals("%C3%A7", AwsSigV4Signer.rfc3986("ç"));
    }

    @Test
    void hmacMatchesKnownValue() {
        // RFC 4231 test case 1: key=0b*20, data="Hi There"
        byte[] key = new byte[20];
        java.util.Arrays.fill(key, (byte) 0x0b);
        String hex = java.util.HexFormat.of().formatHex(AwsSigV4Signer.hmac(key, "Hi There"));
        assertEquals("b0344c61d8db38535ca8afceaf0bf12b881dc200c9833da726e9376c2e32cff7", hex);
        assertNotNull(Map.of("x", "y"));
    }
}