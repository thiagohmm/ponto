package ponto.tools.http.domain;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * Minimal AWS Signature Version 4 signer (pure domain — javax.crypto only, no
 * AWS SDK). Produces the {@code Authorization}, {@code X-Amz-Date} and
 * {@code X-Amz-Content-SHA256} headers for a request. Credentials are passed
 * by the caller (possibly resolved from the OS keychain upstream).
 */
public final class AwsSigV4Signer {
    public static final String ALGORITHM = "AWS4-HMAC-SHA256";

    /** Credentials and target for signing. */
    public record Credentials(String accessKeyId, String secretAccessKey, String sessionToken) { }

    /** Result: headers to add to the request. */
    public record Signature(String authorization, String amzDate, String contentSha256, String sessionToken) { }

    private static final DateTimeFormatter AMZ_DATE = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'", Locale.ROOT);
    private static final DateTimeFormatter DATE_STAMP = DateTimeFormatter.ofPattern("yyyyMMdd", Locale.ROOT);

    private AwsSigV4Signer() { }

    /**
     * Signs the request. {@code body} is the exact payload (may be empty).
     *
     * @param method  HTTP method (e.g. GET)
     * @param url     full request URL (query included)
     * @param headers existing headers (Host is derived from the URL)
     * @param body    request body bytes
     * @param service e.g. "s3", "execute-api", "logs"
     * @param region  e.g. "us-east-1"
     */
    public static Signature sign(String method, String url, List<HttpModels.Header> headers, byte[] body,
                                 String service, String region, Credentials creds) {
        validate(method, url, service, region, creds);
        Instant now = Instant.now();
        String amzDate = AMZ_DATE.format(now.atZone(ZoneOffset.UTC));
        String dateStamp = DATE_STAMP.format(now.atZone(ZoneOffset.UTC));
        return signAt(method, url, headers, body, service, region, creds, amzDate, dateStamp);
    }

    /** Overload with an explicit timestamp (used by tests against AWS vectors). */
    public static Signature sign(String method, String url, List<HttpModels.Header> headers, byte[] body,
                                 String service, String region, Credentials creds, Instant timestamp) {
        validate(method, url, service, region, creds);
        String amzDate = AMZ_DATE.format(timestamp.atZone(ZoneOffset.UTC));
        String dateStamp = DATE_STAMP.format(timestamp.atZone(ZoneOffset.UTC));
        return signAt(method, url, headers, body, service, region, creds, amzDate, dateStamp);
    }

    private static void validate(String method, String url, String service, String region, Credentials creds) {
        if (url == null || url.isBlank()) throw new IllegalArgumentException("URL obrigatória para assinar SigV4.");
        if (service == null || service.isBlank()) throw new IllegalArgumentException("service obrigatório para SigV4.");
        if (region == null || region.isBlank()) throw new IllegalArgumentException("region obrigatória para SigV4.");
        if (creds == null || creds.accessKeyId() == null || creds.accessKeyId().isBlank()
                || creds.secretAccessKey() == null || creds.secretAccessKey().isBlank()) {
            throw new IllegalArgumentException("Credenciais AWS obrigatórias para SigV4.");
        }
        URI uri = URI.create(url);
        if (uri.getHost() == null) throw new IllegalArgumentException("URL inválida para SigV4.");
    }

    private static Signature signAt(String method, String url, List<HttpModels.Header> headers, byte[] body,
                                    String service, String region, Credentials creds,
                                    String amzDate, String dateStamp) {
        URI uri = URI.create(url);
        String host = uri.getHost();
        String canonicalUri = canonicalUri(uri.getRawPath());
        String canonicalQuery = canonicalQuery(uri.getRawQuery());
        String payloadHash = sha256Hex(body == null ? new byte[0] : body);

        TreeMap<String, String> toSign = new TreeMap<>();
        toSign.put("host", hostWithPort(uri));
        toSign.put("x-amz-date", amzDate);
        if (creds.sessionToken() != null && !creds.sessionToken().isBlank()) {
            toSign.put("x-amz-security-token", creds.sessionToken().trim());
        }
        if (headers != null) {
            for (HttpModels.Header h : headers) {
                if (h == null || h.name() == null || h.name().isBlank()) continue;
                String n = h.name().trim().toLowerCase(Locale.ROOT);
                if (n.equals("content-length") || n.equals("connection") || n.equals("expect")
                        || n.equals("authorization") || n.equals("user-agent")) continue;
                toSign.put(n, h.value() == null ? "" : h.value().trim());
            }
        }

        StringBuilder canonicalHeaders = new StringBuilder();
        StringBuilder signedHeaders = new StringBuilder();
        for (Map.Entry<String, String> e : toSign.entrySet()) {
            canonicalHeaders.append(e.getKey()).append(':').append(e.getValue()).append('\n');
            if (signedHeaders.length() > 0) signedHeaders.append(';');
            signedHeaders.append(e.getKey());
        }

        String canonicalRequest = String.join("\n",
                method == null ? "GET" : method.toUpperCase(Locale.ROOT),
                canonicalUri,
                canonicalQuery,
                canonicalHeaders.toString(),
                signedHeaders.toString(),
                payloadHash);

        String credentialScope = dateStamp + "/" + region + "/" + service + "/aws4_request";
        String stringToSign = ALGORITHM + "\n" + amzDate + "\n" + credentialScope + "\n" + sha256Hex(canonicalRequest.getBytes(StandardCharsets.UTF_8));

        byte[] signingKey = hmac(("AWS4" + creds.secretAccessKey()).getBytes(StandardCharsets.UTF_8), dateStamp);
        signingKey = hmac(signingKey, region);
        signingKey = hmac(signingKey, service);
        signingKey = hmac(signingKey, "aws4_request");
        String signature = hex(hmac(signingKey, stringToSign));

        String authorization = ALGORITHM + " Credential=" + creds.accessKeyId() + "/" + credentialScope
                + ", SignedHeaders=" + signedHeaders + ", Signature=" + signature;
        return new Signature(authorization, amzDate, payloadHash, creds.sessionToken());
    }

    // —— helpers ——

    private static String hostWithPort(URI uri) {
        int port = uri.getPort();
        boolean defaultPort = ("https".equalsIgnoreCase(uri.getScheme()) && port == 443)
                || ("http".equalsIgnoreCase(uri.getScheme()) && port == 80);
        if (port == -1 || defaultPort) return uri.getHost();
        return uri.getHost() + ":" + port;
    }

    /** Percent-encode each path segment (RFC 3986); keep '/' separators. */
    static String canonicalUri(String rawPath) {
        if (rawPath == null || rawPath.isEmpty()) return "/";
        String[] segments = rawPath.split("/", -1);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < segments.length; i++) {
            if (i > 0) sb.append('/');
            sb.append(rfc3986(segments[i]));
        }
        return sb.length() == 0 ? "/" : sb.toString();
    }

    /** Sort by encoded name, then encoded value; re-encode both. */
    static String canonicalQuery(String rawQuery) {
        if (rawQuery == null || rawQuery.isEmpty()) return "";
        List<String> pairs = new ArrayList<>();
        for (String p : rawQuery.split("&")) {
            if (p.isEmpty()) continue;
            int eq = p.indexOf('=');
            String name = eq < 0 ? p : p.substring(0, eq);
            String value = eq < 0 ? "" : p.substring(eq + 1);
            String en = rfc3986(decode(name));
            String ev = rfc3986(decode(value));
            pairs.add(en + (eq < 0 ? "" : "=" + ev));
        }
        Collections.sort(pairs);
        return String.join("&", pairs);
    }

    private static String decode(String s) {
        try {
            return URLDecoder.decode(s, StandardCharsets.UTF_8);
        } catch (Exception e) {
            return s;
        }
    }

    /** RFC 3986 percent-encoding (space → %20, unreserved kept). */
    static String rfc3986(String s) {
        if (s == null) return "";
        StringBuilder sb = new StringBuilder();
        byte[] bytes = s.getBytes(StandardCharsets.UTF_8);
        for (byte b : bytes) {
            char c = (char) (b & 0xFF);
            if ((c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9')
                    || c == '-' || c == '_' || c == '.' || c == '~') {
                sb.append(c);
            } else {
                sb.append('%').append(String.format("%02X", b & 0xFF));
            }
        }
        return sb.toString();
    }

    static byte[] hmac(byte[] key, String data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            return mac.doFinal(data.getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            throw new IllegalStateException("HmacSHA256 indisponível", e);
        }
    }

    static String sha256Hex(byte[] data) {
        try {
            return hex(MessageDigest.getInstance("SHA-256").digest(data));
        } catch (Exception e) {
            throw new IllegalStateException("SHA-256 indisponível", e);
        }
    }

    private static String hex(byte[] bytes) {
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) sb.append(String.format("%02x", b & 0xFF));
        return sb.toString();
    }
}