package ponto.tools.http.adapter.out.http;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.Executors;

import static org.junit.jupiter.api.Assertions.*;

class HttpExecutorTest {

    private HttpServer server;
    private String base;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/echo", exchange -> {
            byte[] body = exchange.getRequestBody().readAllBytes();
            String method = exchange.getRequestMethod();
            String auth = exchange.getRequestHeaders().getFirst("Authorization");
            String payload = method + "|" + (auth == null ? "" : auth) + "|" + new String(body, StandardCharsets.UTF_8);
            byte[] out = payload.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "text/plain; charset=utf-8");
            exchange.getResponseHeaders().add("X-Test", "ok");
            exchange.sendResponseHeaders(201, out.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(out);
            }
        });
        server.createContext("/bin", exchange -> {
            byte[] out = new byte[] { 0, 1, 2, 3, 4 };
            exchange.getResponseHeaders().add("Content-Type", "application/octet-stream");
            exchange.sendResponseHeaders(200, out.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(out);
            }
        });
        server.createContext("/upload", exchange -> {
            byte[] body = exchange.getRequestBody().readAllBytes();
            String ct = exchange.getRequestHeaders().getFirst("Content-Type");
            String payload = (ct == null ? "" : ct) + "|" + HexFormat.of().formatHex(body);
            byte[] out = payload.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "text/plain");
            exchange.sendResponseHeaders(200, out.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(out);
            }
        });
        server.setExecutor(Executors.newCachedThreadPool());
        server.start();
        base = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @AfterEach
    void stop() {
        if (server != null) server.stop(0);
    }

    /**
     * Servidor HTTP mínimo em socket cru: o com.sun.net.httpserver não envia
     * os headers até o handler terminar, o que inviabiliza testar respostas
     * truncadas e lentas no meio do corpo.
     */
    private String startRawServer(RawHandler handler) throws IOException {
        ServerSocket ss = new ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"));
        Thread t = new Thread(() -> {
            while (!ss.isClosed()) {
                try (Socket s = ss.accept()) {
                    s.setSoTimeout(5000);
                    InputStream in = s.getInputStream();
                    StringBuilder head = new StringBuilder();
                    int b;
                    while ((b = in.read()) != -1) {
                        head.append((char) b);
                        if (head.toString().endsWith("\r\n\r\n")) break;
                    }
                    handler.handle(s, head.toString());
                } catch (IOException | RuntimeException e) {
                    return;
                } catch (Exception e) {
                    return;
                }
            }
        });
        t.setDaemon(true);
        t.start();
        return "http://127.0.0.1:" + ss.getLocalPort();
    }

    private interface RawHandler {
        void handle(Socket socket, String requestHead) throws Exception;
    }

    @Test
    void postsAndReturnsHeaders() {
        var ex = new HttpExecutor();
        var res = ex.send(new HttpExecutor.Request(
                "POST",
                base + "/echo",
                List.of(new HttpExecutor.Header("Authorization", "Bearer x")),
                "{\"n\":1}",
                true,
                10
        ));
        assertNull(res.error());
        assertEquals(201, res.status());
        assertTrue(res.elapsedMs() >= 0);
        assertEquals("POST|Bearer x|{\"n\":1}", res.body());
        assertFalse(res.bodyBase64());
        assertTrue(res.headers().stream().anyMatch(h -> h.name().equalsIgnoreCase("X-Test") && h.value().equals("ok")));
    }

    @Test
    void binaryAsBase64() {
        var res = new HttpExecutor().send(new HttpExecutor.Request(
                "GET", base + "/bin", List.of(), "", true, 10));
        assertNull(res.error());
        assertEquals(200, res.status());
        assertTrue(res.bodyBase64());
        assertEquals("AAECAwQ=", res.body());
    }

    @Test
    void badUrl() {
        var res = new HttpExecutor().send(new HttpExecutor.Request(
                "GET", "not a url", List.of(), "", true, 5));
        assertNotNull(res.error());
        assertEquals(0, res.status());
    }

    @Test
    void bodyBytesIsRealByteCount() {
        var res = new HttpExecutor().send(new HttpExecutor.Request(
                "GET", base + "/bin", List.of(), "", true, 10));
        assertEquals(5, res.bodyBytes());
    }

    @Test
    void pooledClientsAreReusedPerConfig() {
        var ex = new HttpExecutor();
        var c1 = ex.clientFor(new HttpExecutor.ClientKey(true, null, null));
        var c2 = ex.clientFor(new HttpExecutor.ClientKey(true, null, null));
        assertSame(c1, c2);
        var c3 = ex.clientFor(new HttpExecutor.ClientKey(false, null, null));
        assertNotSame(c1, c3);
    }

    @Test
    void elapsedCoversBodyRead() throws Exception {
        String url = startRawServer((socket, head) -> {
            OutputStream os = socket.getOutputStream();
            os.write(("HTTP/1.1 200 OK\r\nContent-Type: text/plain\r\nContent-Length: 10\r\nConnection: close\r\n\r\n")
                    .getBytes(StandardCharsets.UTF_8));
            os.flush();
            Thread.sleep(1200);
            os.write("0123456789".getBytes(StandardCharsets.UTF_8));
            os.flush();
        });
        var res = new HttpExecutor().send(new HttpExecutor.Request(
                "GET", url, List.of(), "", true, 10));
        assertNull(res.error());
        assertEquals(200, res.status());
        assertEquals("0123456789", res.body());
        assertTrue(res.elapsedMs() >= 1000, "elapsed " + res.elapsedMs() + "ms deve cobrir a leitura do body");
    }

    @Test
    void readFailureIsReportedAsError() throws Exception {
        String url = startRawServer((socket, head) -> {
            OutputStream os = socket.getOutputStream();
            // declara 100 bytes, escreve 5 e fecha — a leitura deve falhar com erro
            os.write(("HTTP/1.1 200 OK\r\nContent-Type: text/plain\r\nContent-Length: 100\r\nConnection: close\r\n\r\nshort")
                    .getBytes(StandardCharsets.UTF_8));
            os.flush();
        });
        var res = new HttpExecutor().send(new HttpExecutor.Request(
                "GET", url, List.of(), "", true, 10));
        assertNotNull(res.error());
        assertEquals(200, res.status());
    }

    @Test
    void binaryUploadRoundTrip() {
        byte[] data = new byte[] { 0, 1, 2, (byte) 0xFF, 4 };
        var req = new HttpExecutor.Request("POST", base + "/upload", List.of(), null, true, 10,
                HttpExecutor.DEFAULT_MAX_BYTES, Base64.getEncoder().encodeToString(data),
                "application/octet-stream", null, null, null, null);
        var res = new HttpExecutor().send(req);
        assertNull(res.error());
        assertTrue(res.body().startsWith("application/octet-stream|"), res.body());
        String hex = res.body().substring("application/octet-stream|".length());
        assertArrayEquals(data, HexFormat.of().parseHex(hex));
    }

    @Test
    void multipartUploadCarriesFile() {
        byte[] data = "hello file".getBytes(StandardCharsets.UTF_8);
        var file = new HttpExecutor.FilePart("arquivo", "a.txt", "text/plain",
                Base64.getEncoder().encodeToString(data));
        var req = new HttpExecutor.Request("POST", base + "/upload", List.of(), null, true, 10,
                HttpExecutor.DEFAULT_MAX_BYTES, null, null, List.of(file), null, null, null);
        var res = new HttpExecutor().send(req);
        assertNull(res.error());
        assertTrue(res.body().startsWith("multipart/form-data"), res.body());
        assertTrue(res.body().contains(HexFormat.of().formatHex("a.txt".getBytes(StandardCharsets.UTF_8))), res.body());
        assertTrue(res.body().contains(HexFormat.of().formatHex(data)), res.body());
    }

    @Test
    void cancelInterruptsBodyRead() throws Exception {
        String url = startRawServer((socket, head) -> {
            OutputStream os = socket.getOutputStream();
            os.write(("HTTP/1.1 200 OK\r\nContent-Type: text/plain\r\nContent-Length: 10\r\nConnection: close\r\n\r\n")
                    .getBytes(StandardCharsets.UTF_8));
            os.flush();
            Thread.sleep(2000);
            os.write("0123456789".getBytes(StandardCharsets.UTF_8));
            os.flush();
        });
        var ex = new HttpExecutor();
        var req = new HttpExecutor.Request("GET", url, List.of(), "", true, 10,
                HttpExecutor.DEFAULT_MAX_BYTES, null, null, null, "req-1", null, null);
        final String[] error = new String[1];
        Thread t = new Thread(() -> {
            var res = ex.send(req);
            error[0] = res.error();
        });
        long start = System.nanoTime();
        t.start();
        Thread.sleep(300);
        assertTrue(ex.cancel("req-1"));
        t.join(5000);
        long ms = (System.nanoTime() - start) / 1_000_000L;
        assertEquals("Requisição cancelada.", error[0]);
        assertTrue(ms < 1800, "cancelamento deveria interromper antes do body completo (" + ms + "ms)");
    }
}