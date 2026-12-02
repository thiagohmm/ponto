package ponto.tools.http.application.port.out;

public interface SystemAwakePort {
    boolean isSupported();
    boolean isActive();
    boolean isStarting();
    String lastError();
    boolean start();
    void stop();
}
