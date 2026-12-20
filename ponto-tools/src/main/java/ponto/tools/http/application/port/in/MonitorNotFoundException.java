package ponto.tools.http.application.port.in;

/** Thrown when a monitor id is unknown; mapped to HTTP 404 by the routes. */
public class MonitorNotFoundException extends RuntimeException {
    public MonitorNotFoundException(String id) {
        super("Monitor não encontrado: " + id);
    }
}
