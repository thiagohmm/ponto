package ponto.tools.http.application.port.out;

import java.util.Map;

public interface OAuth2Port {
    String start(Map<String, Object> config);
    void rememberConnection(String connectionId, String tokenUrl, String clientId, String clientSecret);
    Map<String, Object> callback(String code, String state);
    String accessToken(String connectionId);
    String refresh(String connectionId);
    boolean connected(String connectionId);
    void disconnect(String connectionId);
    Map<String, Object> jwtHeader(String jwt);
    Map<String, Object> jwtPayload(String jwt);
    boolean jwtUsable(String jwt);

    /** OIDC discovery (Fase 5). */
    default Map<String, Object> discover(String issuer) { throw new UnsupportedOperationException(); }

    /** OAuth2 Client Credentials grant (Fase 5). */
    default Map<String, Object> clientCredentials(Map<String, Object> config) { throw new UnsupportedOperationException(); }
}
