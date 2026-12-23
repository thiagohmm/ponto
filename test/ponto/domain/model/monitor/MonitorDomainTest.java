package ponto.domain.model.monitor;
import org.junit.jupiter.api.Test;
import ponto.domain.exception.Bad;
import java.time.Instant; import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
class MonitorDomainTest {
  MonitorConfig cfg(int threshold){ return MonitorConfig.of("api","r1","",60,30,200,500,threshold,"",""); }
  @Test void transitionsAndRecovery(){
    var t=MonitorTransitions.apply(MonitorStatus.PENDING,0,MonitorTransitions.Outcome.FAILURE,3);
    assertEquals(MonitorStatus.DEGRADED,t.status()); assertEquals(1,t.consecutiveFailures());
    t=MonitorTransitions.apply(MonitorStatus.DEGRADED,1,MonitorTransitions.Outcome.FAILURE,3); assertEquals(MonitorStatus.DEGRADED,t.status());
    t=MonitorTransitions.apply(MonitorStatus.DEGRADED,2,MonitorTransitions.Outcome.FAILURE,3); assertEquals(MonitorStatus.DOWN,t.status()); assertEquals(3,t.consecutiveFailures());
    t=MonitorTransitions.apply(MonitorStatus.DOWN,3,MonitorTransitions.Outcome.SUCCESS,3); assertEquals(MonitorStatus.HEALTHY,t.status()); assertEquals(0,t.consecutiveFailures());
    t=MonitorTransitions.apply(MonitorStatus.HEALTHY,0,MonitorTransitions.Outcome.SLOW,3); assertEquals(MonitorStatus.DEGRADED,t.status());
    t=MonitorTransitions.apply(MonitorStatus.PAUSED,2,MonitorTransitions.Outcome.FAILURE,3); assertEquals(MonitorStatus.PAUSED,t.status()); assertEquals(2,t.consecutiveFailures());
  }
  @Test void evaluateStatusLatencyValidation(){
    assertEquals(MonitorTransitions.Outcome.SUCCESS, MonitorTransitions.evaluate(true,200,200,100,500,null));
    assertEquals(MonitorTransitions.Outcome.SLOW, MonitorTransitions.evaluate(true,200,200,600,500,null));
    assertEquals(MonitorTransitions.Outcome.FAILURE, MonitorTransitions.evaluate(true,500,200,100,500,null));
    assertEquals(MonitorTransitions.Outcome.FAILURE, MonitorTransitions.evaluate(true,200,200,100,500,false));
    assertEquals(MonitorTransitions.Outcome.FAILURE, MonitorTransitions.evaluate(false,0,200,0,500,null));
  }
  @Test void validationConfigAndJson(){
    assertThrows(Bad.class, () -> MonitorConfig.of("x","r1","",4,30,200,0,3,"",""));
    assertThrows(Bad.class, () -> MonitorConfig.of("x","r1","",60,30,200,0,3,"data.status",""));
    assertEquals(true, JsonFieldValidator.check("{\"data\":{\"status\":\"ok\",\"n\":42}}","data.status","ok"));
    assertEquals(true, JsonFieldValidator.check("{\"data\":{\"n\":42}}","data.n","42"));
    assertEquals(false, JsonFieldValidator.check("{\"data\":{\"status\":\"down\"}}","data.status","ok"));
    assertEquals(false, JsonFieldValidator.check("not json","data.status","ok"));
    assertNull(JsonFieldValidator.check(null,"",""));
  }
  @Test void statsAvailabilityAndP95(){
    List<MonitorRun> runs=new ArrayList<>();
    for(int i=1;i<=10;i++) runs.add(new MonitorRun(i,1,Instant.now(), i<=9?200:500, i*10L, i<=9, true, true, ""));
    var s=MonitorStats.of(runs); assertEquals(90.0,s.availabilityPercent()); assertEquals(55.0,s.avgLatencyMs()); assertEquals(100.0,s.p95LatencyMs());
    assertEquals(0.0, MonitorStats.of(List.of()).availabilityPercent());
  }
  @Test void sanitizerRedactsSecrets(){
    String s=SecretSanitizer.sanitize("Authorization: Bearer abc123 token=xyz password=hunter2 https://u:p@host/x?api_key=sek");
    assertFalse(s.contains("abc123")); assertFalse(s.contains("xyz")); assertFalse(s.contains("hunter2")); assertFalse(s.contains("sek")); assertFalse(s.contains("u:p@"));
    assertTrue(SecretSanitizer.isSensitiveHeader("Authorization"));
  }
  @Test void resolverInterpolatesAndAuth(){
    Map<String,Object> col=new LinkedHashMap<>();
    col.put("collectionVariables", Map.of("base","http://local"));
    col.put("environments", List.of(Map.of("id","e1","variables",Map.of("base","http://env"))));
    col.put("activeEnvironmentId","e1");
    col.put("items", List.of(Map.of("id","r1","method","GET","url","{{base}}/x","headers",List.of(Map.of("name","X-K","value","{{base}}","enabled",true)),"auth",Map.of("type","bearer","token","tok"))));
    var r=RequestResolver.resolve(col,"r1",""); assertEquals("http://env/x",r.url()); assertEquals("http://env",r.headers().get(0).getValue());
    assertEquals("Bearer tok", r.headers().get(1).getValue());
    assertNull(RequestResolver.resolve(col,"missing",""));
  }
}
