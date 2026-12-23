package ponto.adapter.out.monitor;
import com.sun.net.httpserver.*;
import org.junit.jupiter.api.*;
import ponto.application.port.out.MonitorHttpPort;
import ponto.domain.model.monitor.RequestResolver;
import java.net.InetSocketAddress; import java.nio.charset.StandardCharsets; import java.util.List;
import java.util.concurrent.CountDownLatch; import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean; import java.util.concurrent.atomic.AtomicReference;
import static org.junit.jupiter.api.Assertions.*;
class MonitorHttpExecutorTest {
  HttpServer server;
  final CountDownLatch hangArrived = new CountDownLatch(1);
  final CountDownLatch hangRelease = new CountDownLatch(1);
  @BeforeEach void up() throws Exception { server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
    server.createContext("/ok", ex->{ ex.sendResponseHeaders(200,2); ex.getResponseBody().write("ok".getBytes(StandardCharsets.UTF_8)); ex.close(); });
    server.createContext("/slow", ex->{ try{ Thread.sleep(3000);}catch(Exception ignored){} ex.sendResponseHeaders(200,2); ex.getResponseBody().write("ok".getBytes(StandardCharsets.UTF_8)); ex.close(); });
    server.createContext("/hang", ex->{ hangArrived.countDown(); try{ hangRelease.await(); }catch(InterruptedException e){ Thread.currentThread().interrupt(); } });
    server.createContext("/big", ex->{ byte[] b=new byte[2*1024*1024]; ex.sendResponseHeaders(200,b.length); ex.getResponseBody().write(b); ex.close(); });
    server.createContext("/slow-body", ex->{ ex.sendResponseHeaders(200,0); var out=ex.getResponseBody(); out.write("partial".getBytes(StandardCharsets.UTF_8)); out.flush(); try{ Thread.sleep(3000); }catch(Exception ignored){} try{ out.write(" tail".getBytes(StandardCharsets.UTF_8)); }catch(Exception ignored){} out.close(); });
    server.start(); }
  @AfterEach void down(){ hangRelease.countDown(); server.stop(0); }
  @Test void okAndTimeout(){
    var ex=new MonitorHttpExecutor(); String base="http://127.0.0.1:"+server.getAddress().getPort();
    var ok=ex.execute(new RequestResolver.Resolved("GET",base+"/ok",List.of(),null),5);
    assertEquals(200,ok.status()); assertNull(ok.error()); assertEquals("ok",ok.body());
    var slow=ex.execute(new RequestResolver.Resolved("GET",base+"/slow",List.of(),null),1);
    assertNotNull(slow.error()); assertTrue(slow.error().contains("timeout"));
    ex.close();
  }
  @Test void interruptIsCancellationNotFailure() throws Exception {
    var ex=new MonitorHttpExecutor(); String base="http://127.0.0.1:"+server.getAddress().getPort();
    var got=new AtomicReference<MonitorHttpPort.Result>();
    var flag=new AtomicBoolean();
    var t=new Thread(()->{ got.set(ex.execute(new RequestResolver.Resolved("GET",base+"/hang",List.of(),null),30)); flag.set(Thread.currentThread().isInterrupted()); });
    t.start();
    assertTrue(hangArrived.await(5,TimeUnit.SECONDS));
    t.interrupt();
    t.join(5000);
    assertFalse(t.isAlive());
    assertNull(got.get().error(), "interruption is a cancellation, not a transport failure");
    assertTrue(flag.get(), "the interrupt flag must survive so the caller can skip recording");
    ex.close();
  }
  @Test void oversizedBodyIsTruncatedNotFailed() {
    var ex=new MonitorHttpExecutor(); String base="http://127.0.0.1:"+server.getAddress().getPort();
    var res=ex.execute(new RequestResolver.Resolved("GET",base+"/big",List.of(),null),10);
    assertEquals(200,res.status()); assertNull(res.error()); assertTrue(res.bodyTruncated()); assertEquals("",res.body());
    var ok=ex.execute(new RequestResolver.Resolved("GET",base+"/ok",List.of(),null),5);
    assertEquals(200,ok.status()); assertEquals("ok",ok.body()); assertFalse(ok.bodyTruncated());
    ex.close();
  }
  @Test void slowBodyCannotStallWorkerPastTimeout() {
    var ex=new MonitorHttpExecutor(); String base="http://127.0.0.1:"+server.getAddress().getPort();
    var res=ex.execute(new RequestResolver.Resolved("GET",base+"/slow-body",List.of(),null),1);
    assertNotNull(res.error()); assertTrue(res.error().contains("timeout"));
    ex.close();
  }
}