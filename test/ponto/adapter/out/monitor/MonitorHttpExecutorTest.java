package ponto.adapter.out.monitor;
import com.sun.net.httpserver.*;
import org.junit.jupiter.api.*;
import java.net.InetSocketAddress; import java.nio.charset.StandardCharsets;
import static org.junit.jupiter.api.Assertions.*;
class MonitorHttpExecutorTest {
  HttpServer server;
  @BeforeEach void up() throws Exception { server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
    server.createContext("/ok", ex->{ ex.sendResponseHeaders(200,2); ex.getResponseBody().write("ok".getBytes(StandardCharsets.UTF_8)); ex.close(); });
    server.createContext("/slow", ex->{ try{ Thread.sleep(3000);}catch(Exception ignored){} ex.sendResponseHeaders(200,2); ex.getResponseBody().write("ok".getBytes(StandardCharsets.UTF_8)); ex.close(); });
    server.start(); }
  @AfterEach void down(){ server.stop(0); }
  @Test void okAndTimeout(){
    var ex=new MonitorHttpExecutor(); String base="http://127.0.0.1:"+server.getAddress().getPort();
    var ok=ex.execute(new ponto.domain.model.monitor.RequestResolver.Resolved("GET",base+"/ok",java.util.List.of(),null),5);
    assertEquals(200,ok.status()); assertNull(ok.error());
    var slow=ex.execute(new ponto.domain.model.monitor.RequestResolver.Resolved("GET",base+"/slow",java.util.List.of(),null),1);
    assertNotNull(slow.error()); assertTrue(slow.error().contains("timeout"));
  }
}
