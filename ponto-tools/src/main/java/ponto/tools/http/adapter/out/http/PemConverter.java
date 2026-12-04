package ponto.tools.http.adapter.out.http;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.Locale;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Converts PEM certificate/key files to PKCS12 keystores using the local
 * {@code openssl} binary (available on WSL2/Windows). No BouncyCastle:
 * conversion is delegated to openssl and the resulting .p12 is cached in the
 * system temp directory keyed by a hash of the source file contents.
 */
final class PemConverter {
    private static final ConcurrentHashMap<String, String> cache = new ConcurrentHashMap<>();
    private static final String PASS = "ponto-http";

    private PemConverter() { }

    /**
     * Returns a keystore path usable by the JVM TLS stack. Non-PEM paths are
     * returned unchanged. PEM inputs are converted to a cached .p12 file.
     */
    static String resolve(String path, String password) {
        if (path == null || path.isBlank()) return path;
        String p = path.toLowerCase(Locale.ROOT);
        if (!p.endsWith(".pem") && !p.endsWith(".crt") && !p.endsWith(".cer") && !p.endsWith(".key")) {
            return path;
        }
        String cached = cache.get(path);
        if (cached != null && Files.exists(Path.of(cached))) return cached;
        String out = convert(Path.of(path));
        cache.put(path, out);
        return out;
    }

    private static String convert(Path pem) {
        if (!Files.exists(pem)) {
            throw new IllegalArgumentException("Arquivo PEM não encontrado: " + pem);
        }
        String name = pem.getFileName().toString().replaceAll("[^A-Za-z0-9._-]", "_");
        String hash = sha1(pem.toString()).substring(0, 12);
        Path out = Path.of(System.getProperty("java.io.tmpdir"), "ponto-http-p12-" + hash + "-" + name + ".p12");
        try {
            if (Files.exists(out) && Files.size(out) > 0) return out.toString();
        } catch (IOException ignored) { /* convert below */ }
        String cmdLine;
        if (looksLikePrivateKey(pem)) {
            // bundle (cert + private key) or standalone private key → PKCS12 with key
            cmdLine = String.join(" ",
                    "openssl", "pkcs12", "-export",
                    "-inkey " + q(pem), "-in " + q(pem),
                    "-out " + q(out), "-passout pass:" + PASS);
        } else {
            // certificate only → PKCS12 truststore via keytool import
            cmdLine = String.join(" ",
                    "keytool", "-importcert", "-noprompt",
                    "-alias", "ponto-" + hash,
                    "-file " + q(pem),
                    "-keystore " + q(out),
                    "-storetype PKCS12",
                    "-storepass " + PASS);
        }
        try {
            ProcessBuilder pb = new ProcessBuilder("bash", "-lc", cmdLine);
            pb.redirectErrorStream(true);
            Process proc = pb.start();
            String output = new String(proc.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            int code = proc.waitFor();
            if (code != 0 || !Files.exists(out) || Files.size(out) == 0) {
                throw new IllegalArgumentException("Falha ao converter PEM para PKCS12 (exit " + code + "): "
                        + firstLine(output));
            }
            return out.toString();
        } catch (IOException e) {
            throw new IllegalArgumentException("openssl/keytool indisponível para converter PEM: " + e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalArgumentException("Conversão PEM interrompida.");
        }
    }

    private static boolean looksLikePrivateKey(Path pem) {
        try {
            String head = Files.readString(pem, StandardCharsets.UTF_8);
            return head.contains("PRIVATE KEY");
        } catch (IOException e) {
            return false;
        }
    }

    private static String q(Path p) {
        return "'" + p.toString().replace("'", "'\\''") + "'";
    }

    private static String firstLine(String s) {
        if (s == null || s.isBlank()) return "sem saída";
        String[] lines = s.trim().split("\n");
        return lines.length == 0 ? "sem saída" : lines[0].trim();
    }

    private static String sha1(String s) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-1");
            byte[] d = md.digest(s.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte b : d) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (Exception e) {
            return String.valueOf(s.hashCode());
        }
    }
}