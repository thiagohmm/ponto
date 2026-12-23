package ponto.domain.model.monitor;
public enum MonitorStatus { PENDING, HEALTHY, DEGRADED, DOWN, PAUSED;
  public static MonitorStatus of(String s){ try{return valueOf(s);}catch(Exception e){return PENDING;} } }
