package ponto.tools.http.application.port.in;

import java.util.Map;

public interface ManageOAuth2UseCase {
    String start(Map<String, Object> config);
    void rememberConnection(String connectionId, String tokenUrl, String clientId, String clientSecret);
    Map<String, Object> callback(String code, String state);
    boolean connected(String connectionId);
    String accessToken(String connectionId);
    String refresh(String connectionId);
    void disconnect(String connectionId);
    Map<String, Object> jwtHeader(String jwt);
    Map<String, Object> jwtPayload(String jwt);
    boolean jwtUsable(String jwt);
}
