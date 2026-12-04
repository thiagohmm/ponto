package ponto.tools.http.adapter.out.http;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class HttpExecutorFileTransferTest {

    private HttpServer server;
    private String base;

    @BeforeEach
    void setUp() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.start();
        base = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @AfterEach
    void tearDown() {
        if (server != null) server.stop(0);
    }

    @Test
    void multipartUploadSendsFileBytes(@TempDir Path tmp) throws Exception {
        AtomicReference<String> contentType = new AtomicReference<>();
        AtomicReference<byte[]> body = new AtomicReference<>();
        server.createContext("/upload", exchange -> {
            contentType.set(String.valueOf(exchange.getRequestHeaders().getFirst("Content-Type")));
            body.set(exchange.getRequestBody().readAllBytes());
            byte[] out = "{\"ok\":true}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, out.length);
            exchange.getResponseBody().write(out);
            exchange.close();
        });

        byte[] file = "conteúdo do arquivo\n".getBytes(StandardCharsets.UTF_8);
        HttpExecutor.FilePart part = new HttpExecutor.FilePart(
                "arquivo", "nota.txt", "text/plain", Base64.getEncoder().encodeToString(file));
        HttpExecutor.Request req = new HttpExecutor.Request(
                "POST", base + "/upload", List.of(), null, true, 10,
                HttpExecutor.DEFAULT_MAX_BYTES, null, null, List.of(part), null, null, null);

        HttpExecutor executor = new HttpExecutor();
        HttpExecutor.Response res = executor.send(req);

        assertEquals(200, res.status());
        assertNotNull(contentType.get());
        assertTrue(contentType.get().startsWith("multipart/form-data"), contentType.get());
        assertTrue(contentType.get().contains("boundary="), contentType.get());
        String received = new String(body.get(), StandardCharsets.UTF_8);
        assertTrue(received.contains("name=\"arquivo\""), received);
        assertTrue(received.contains("filename=\"nota.txt\""), received);
        assertTrue(received.contains("Content-Type: text/plain"), received);
        assertTrue(received.contains(new String(file, StandardCharsets.UTF_8)), received);
    }

    @Test
    void saveToStreamsBodyToDiskWithoutJsonBase64(@TempDir Path tmp) throws Exception {
        byte[] payload = new byte[200 * 1024];
        for (int i = 0; i < payload.length; i++) payload[i] = (byte) (i % 251);
        server.createContext("/big", exchange -> {
            exchange.getResponseHeaders().set("Content-Type", "application/octet-stream");
            exchange.sendResponseHeaders(200, payload.length);
            exchange.getResponseBody().write(payload);
            exchange.close();
        });

        Path target = tmp.resolve("sub/dir/resposta.bin");
        HttpExecutor.Request req = new HttpExecutor.Request(
                "GET", base + "/big", List.of(), null, true, 10,
                HttpExecutor.DEFAULT_MAX_BYTES, null, null, null, null, null, null, null,
                target.toString());

        HttpExecutor executor = new HttpExecutor();
        HttpExecutor.Response res = executor.send(req);

        assertEquals(200, res.status());
        assertEquals(target.toString(), res.savedTo());
        assertNull(res.body(), "saveTo mode must not carry the body in the response");
        assertEquals(payload.length, res.bodyBytes());
        assertArrayEquals(payload, Files.readAllBytes(target));
    }

    @Test
    void saveToRespectsMaxBytesCap(@TempDir Path tmp) throws Exception {
        byte[] payload = new byte[512 * 1024];
        server.createContext("/big2", exchange -> {
            exchange.sendResponseHeaders(200, payload.length);
            exchange.getResponseBody().write(payload);
            exchange.close();
        });

        Path target = tmp.resolve("cap.bin");
        HttpExecutor.Request req = new HttpExecutor.Request(
                "GET", base + "/big2", List.of(), null, true, 10,
                64 * 1024, null, null, null, null, null, null, null, target.toString());

        HttpExecutor.Response res = new HttpExecutor().send(req);

        assertEquals(200, res.status());
        assertTrue(res.truncated());
        assertEquals(64 * 1024, Files.size(target));
    }
}