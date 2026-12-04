package ponto.tools.http.adapter.out.http;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class HttpExecutorCookieJarTest {

    private ServerSocket server;
    private Thread acceptor;
    private volatile String lastCookieHeader = "";
    private volatile int requests = 0;

    @BeforeEach
    void setUp() throws IOException {
        server = new ServerSocket(0, 50, java.net.InetAddress.getByName("127.0.0.1"));
        acceptor = new Thread(() -> {
            try {
                while (!server.isClosed()) {
                    Socket s = server.accept();
                    new Thread(() -> handle(s)).start();
                }
            } catch (IOException ignored) { }
        });
        acceptor.setDaemon(true);
        acceptor.start();
    }

    @AfterEach
    void tearDown() throws IOException {
        if (server != null) server.close();
    }

    private void handle(Socket s) {
        try (Socket sock = s) {
            java.io.InputStream in = sock.getInputStream();
            StringBuilder head = new StringBuilder();
            int b;
            while ((b = in.read()) != -1) {
                head.append((char) b);
                if (head.length() >= 4 && head.substring(head.length() - 4).equals("\r\n\r\n")) break;
            }
            String cookie = "";
            for (String line : head.toString().split("\r\n")) {
                if (line.toLowerCase().startsWith("cookie:")) cookie = line.substring(7).trim();
            }
            lastCookieHeader = cookie;
            requests++;
            byte[] body = ("{cookie:" + cookie + "}").getBytes(StandardCharsets.UTF_8);
            OutputStream out = sock.getOutputStream();
            out.write(("HTTP/1.1 200 OK\r\n"
                    + "Content-Type: application/json\r\n"
                    + "Content-Length: " + body.length + "\r\n"
                    + "Set-Cookie: session=abc" + requests + "; Path=/\r\n"
                    + "Set-Cookie: theme=dark; Path=/\r\n"
                    + "Connection: close\r\n\r\n").getBytes(StandardCharsets.UTF_8));
            out.write(body);
            out.flush();
        } catch (IOException ignored) { }
    }

    private HttpExecutor.Request req(String cookieJarId) {
        String url = "http://127.0.0.1:" + server.getLocalPort() + "/x";
        return new HttpExecutor.Request("GET", url, List.of(), null, true, 10,
                HttpExecutor.DEFAULT_MAX_BYTES, null, null, null, null, null, null, cookieJarId);
    }

    @Test
    void cookiesAreStoredAndReplayedPerJar() {
        HttpExecutor exec = new HttpExecutor();
        String url0 = "http://127.0.0.1:" + server.getLocalPort() + "/x";
        assertNotBlank(url0);

        HttpExecutor.Response r1 = exec.send(req("jar-1"));
        assertEquals(200, r1.status());

        HttpExecutor.Response r2 = exec.send(req("jar-1"));
        assertEquals(200, r2.status());
        assertTrue(lastCookieHeader.contains("session=abc1"),
                "second request must replay the cookie, got: " + lastCookieHeader);
        assertTrue(lastCookieHeader.contains("theme=dark"));

        // Different jar id must not see the cookies.
        lastCookieHeader = "";
        HttpExecutor.Response r3 = exec.send(req("jar-2"));
        assertEquals(200, r3.status());
        assertEquals("", lastCookieHeader, "different jar must start clean");
    }

    @Test
    void noJarIdMeansNoCookieHeader() {
        HttpExecutor exec = new HttpExecutor();
        exec.send(req(null));
        assertEquals("", lastCookieHeader);
    }

    private static void assertNotBlank(String s) {
        assertNotNull(s);
    }
}