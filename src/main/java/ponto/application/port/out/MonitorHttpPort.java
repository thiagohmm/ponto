package ponto.application.port.out;
import ponto.domain.model.monitor.RequestResolver;
public interface MonitorHttpPort { Result execute(RequestResolver.Resolved req, int timeoutSeconds); record Result(int status, String body, long latencyMs, String error) {} }
