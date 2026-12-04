package ponto.tools.http.adapter.out.http;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class PemConverterTest {

    static boolean opensslAvailable() {
        try {
            Process p = new ProcessBuilder("bash", "-lc", "command -v openssl").start();
            p.waitFor(5, TimeUnit.SECONDS);
            return p.exitValue() == 0;
        } catch (Exception e) {
            return false;
        }
    }

    static Path writeSelfSignedCert(Path dir) throws Exception {
        Path pem = dir.resolve("ca.pem");
        Process p = new ProcessBuilder("bash", "-lc",
                "openssl req -x509 -newkey rsa:2048 -nodes -keyout " + pem + " -out " + pem
                        + " -days 1 -subj /CN=ponto-test 2>/dev/null").start();
        assertTrue(p.waitFor(30, TimeUnit.SECONDS));
        assertEquals(0, p.exitValue(), "openssl req failed");
        // keep only the certificate part (no PRIVATE KEY) for truststore conversion
        String content = Files.readString(pem, StandardCharsets.UTF_8);
        int end = content.indexOf("-----END CERTIFICATE-----");
        String cert = content.substring(0, end + "-----END CERTIFICATE-----".length()) + "\n";
        Files.writeString(pem, cert);
        return pem;
    }

    @Test
    void nonPemPathPassesThrough() {
        assertEquals("/tmp/x.p12", PemConverter.resolve("/tmp/x.p12", "pw"));
        assertNull(PemConverter.resolve(null, null));
        assertEquals("", PemConverter.resolve("", null));
    }

    @Test
    void certificatePemConvertsToPkcs12(@TempDir Path dir) throws Exception {
        assumeTrue(opensslAvailable(), "openssl não disponível");
        Path pem = writeSelfSignedCert(dir);
        String out = PemConverter.resolve(pem.toString(), null);
        assertNotNull(out);
        assertTrue(out.endsWith(".p12"), "expected PKCS12 output, got " + out);
        assertTrue(Files.exists(Path.of(out)));
        assertTrue(Files.size(Path.of(out)) > 0);
        // cache hit returns the same path
        assertEquals(out, PemConverter.resolve(pem.toString(), null));
    }

    @Test
    void missingPemFails() {
        assertThrows(IllegalArgumentException.class,
                () -> PemConverter.resolve("/nonexistent/ponto/ca.pem", null));
    }
}