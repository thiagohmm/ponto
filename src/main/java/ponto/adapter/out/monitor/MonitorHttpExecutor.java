package ponto.adapter.out.monitor;
import ponto.application.port.out.MonitorHttpPort;
import ponto.domain.model.monitor.*;
import java.io.IOException;
import java.net.*; import java.net.http.*; import java.time.Duration;
public final class MonitorHttpExecutor implements MonitorHttpPort {
  private final HttpClient client;
  public MonitorHttpExecutor(){ this(HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL).connectTimeout(Duration.ofSeconds(10)).build()); }
  MonitorHttpExecutor(HttpClient c){ this.client=c; }
  public Result execute(RequestResolver.Resolved req, int timeoutSeconds){
    long start=System.nanoTime();
    try {
      var b=HttpRequest.newBuilder().uri(URI.create(req.url())).timeout(Duration.ofSeconds(timeoutSeconds));
      for(var h:req.headers()) if(!SecretSanitizer.isSensitiveHeader(h.getKey())||true) b.header(h.getKey(), h.getValue());
      if(req.body()!=null&&!req.body().isBlank()&&!req.method().equals("GET")&&!req.method().equals("HEAD")) b.method(req.method(), HttpRequest.BodyPublishers.ofString(req.body()));
      else b.method(req.method(), HttpRequest.BodyPublishers.noBody());
      var res=client.send(b.build(), HttpResponse.BodyHandlers.ofString(java.nio.charset.StandardCharsets.UTF_8));
      long ms=(System.nanoTime()-start)/1_000_000;
      return new Result(res.statusCode(), res.body()==null?"":res.body(), ms, null);
    } catch(HttpTimeoutException e){ return new Result(0,"",(System.nanoTime()-start)/1_000_000,"timeout após "+timeoutSeconds+"s"); }
      catch(IOException e){ return new Result(0,"",(System.nanoTime()-start)/1_000_000, SecretSanitizer.sanitize(e.getMessage())); }
      catch(IllegalArgumentException e){ return new Result(0,"",0, SecretSanitizer.sanitize("URL ou método inválido")); }
      catch(Exception e){ return new Result(0,"",(System.nanoTime()-start)/1_000_000, SecretSanitizer.sanitize(e.getClass().getSimpleName())); }
  }
}
