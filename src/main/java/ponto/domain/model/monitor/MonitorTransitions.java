package ponto.domain.model.monitor;
public final class MonitorTransitions {
  private MonitorTransitions(){}
  public enum Outcome { SUCCESS, SLOW, FAILURE }
  public record Transition(MonitorStatus status, int consecutiveFailures) {}
  public static Transition apply(MonitorStatus current, int consecutiveFailures, Outcome outcome, int failureThreshold){
    if(current==MonitorStatus.PAUSED) return new Transition(MonitorStatus.PAUSED, consecutiveFailures);
    return switch(outcome){
      case SUCCESS -> new Transition(MonitorStatus.HEALTHY, 0);
      case SLOW -> new Transition(MonitorStatus.DEGRADED, 0);
      case FAILURE -> { int f=consecutiveFailures+1; yield new Transition(f>=failureThreshold?MonitorStatus.DOWN:MonitorStatus.DEGRADED, f); }
    };
  }
  public static Outcome evaluate(boolean transportOk, int httpStatus, int expectedStatus, long latencyMs, long maxLatencyMs, Boolean validationPassed){
    if(!transportOk || httpStatus!=expectedStatus || Boolean.FALSE.equals(validationPassed)) return Outcome.FAILURE;
    if(maxLatencyMs>0 && latencyMs>maxLatencyMs) return Outcome.SLOW;
    return Outcome.SUCCESS;
  }
}
