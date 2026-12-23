package ponto.adapter.out.monitor;
import ponto.application.port.out.MonitorHttpPort;
import ponto.domain.model.monitor.*;
import java.io.ByteArrayOutputStream; import java.io.IOException;
import java.net.*; import java.net.http.*; import java.nio.charset.StandardCharsets;
import java.time.Duration; import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
public final class MonitorHttpExecutor implements MonitorHttpPort {
  static final int MAX_BODY_BYTES = 1024 * 1024;
  private final HttpClient client;
  public MonitorHttpExecutor(){ this(HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL).connectTimeout(Duration.ofSeconds(10)).build()); }
  MonitorHttpExecutor(HttpClient c){ this.client=c; }
  public Result execute(RequestResolver.Resolved req, int timeoutSeconds){
    long start=System.nanoTime();
    CompletableFuture<HttpResponse<Void>> future=null;
    try {
      var b=HttpRequest.newBuilder().uri(URI.create(req.url())).timeout(Duration.ofSeconds(timeoutSeconds));
      for(var h:req.headers()) b.header(h.getKey(), h.getValue());
      if(req.body()!=null&&!req.body().isBlank()&&!req.method().equals("GET")&&!req.method().equals("HEAD")) b.method(req.method(), HttpRequest.BodyPublishers.ofString(req.body()));
      else b.method(req.method(), HttpRequest.BodyPublishers.noBody());
      var buf=new ByteArrayOutputStream(); var truncated=new AtomicBoolean();
      future=client.sendAsync(b.build(), HttpResponse.BodyHandlers.ofByteArrayConsumer(chunk -> {
        if(chunk==null||chunk.isEmpty()||truncated.get()) return;
        byte[] part=chunk.get();
        if(part.length==0) return;
        int room=MAX_BODY_BYTES-buf.size();
        if(part.length<=room) buf.write(part,0,part.length); else { buf.write(part,0,room); truncated.set(true); }
      }));
      var res=future.get(timeoutSeconds, TimeUnit.SECONDS);
      return new Result(res.statusCode(), truncated.get()?"":buf.toString(StandardCharsets.UTF_8), (System.nanoTime()-start)/1_000_000, null, truncated.get());
    } catch(InterruptedException e){
      if(future!=null) future.cancel(true);
      Thread.currentThread().interrupt();
      return new Result(0,"",(System.nanoTime()-start)/1_000_000,null);
    } catch(ExecutionException e){
      if(future!=null) future.cancel(true);
      Throwable cause=e.getCause()==null?e:e.getCause();
      if(Thread.currentThread().isInterrupted()||cause instanceof CancellationException) return new Result(0,"",(System.nanoTime()-start)/1_000_000,null);
      return fail(cause,timeoutSeconds,start);
    } catch(TimeoutException e){
      if(future!=null) future.cancel(true);
      return new Result(0,"",(System.nanoTime()-start)/1_000_000,"timeout após "+timeoutSeconds+"s");
    } catch(IllegalArgumentException e){ return new Result(0,"",0, SecretSanitizer.sanitize("URL ou método inválido")); }
    catch(Exception e){ return new Result(0,"",(System.nanoTime()-start)/1_000_000, SecretSanitizer.sanitize(e.getClass().getSimpleName())); }
  }
  private static Result fail(Throwable cause, int timeoutSeconds, long start){
    long ms=(System.nanoTime()-start)/1_000_000;
    if(cause instanceof HttpTimeoutException) return new Result(0,"",ms,"timeout após "+timeoutSeconds+"s");
    if(cause instanceof IOException) return new Result(0,"",ms, SecretSanitizer.sanitize(cause.getMessage()));
    return new Result(0,"",ms, SecretSanitizer.sanitize(cause.getClass().getSimpleName()));
  }
  public void close(){ client.shutdownNow(); try{ client.close(); }catch(Exception ignored){} }
}