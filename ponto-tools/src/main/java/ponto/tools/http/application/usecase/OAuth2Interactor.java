package ponto.tools.http.application.usecase;

import ponto.tools.http.application.port.in.ManageOAuth2UseCase;
import ponto.tools.http.application.port.out.OAuth2Port;

import java.util.Map;

public final class OAuth2Interactor implements ManageOAuth2UseCase {
    private final OAuth2Port oauth;
    public OAuth2Interactor(OAuth2Port oauth) { this.oauth = oauth; }
    @Override public String start(Map<String, Object> config) { return oauth.start(config); }
    @Override public void rememberConnection(String connectionId, String tokenUrl, String clientId, String clientSecret) {
        oauth.rememberConnection(connectionId, tokenUrl, clientId, clientSecret);
    }
    @Override public Map<String, Object> callback(String code, String state) { return oauth.callback(code, state); }
    @Override public boolean connected(String connectionId) { return oauth.connected(connectionId); }
    @Override public String accessToken(String connectionId) { return oauth.accessToken(connectionId); }
    @Override public String refresh(String connectionId) { return oauth.refresh(connectionId); }
    @Override public void disconnect(String connectionId) { oauth.disconnect(connectionId); }
    @Override public Map<String, Object> jwtHeader(String jwt) { return oauth.jwtHeader(jwt); }
    @Override public Map<String, Object> jwtPayload(String jwt) { return oauth.jwtPayload(jwt); }
    @Override public boolean jwtUsable(String jwt) { return oauth.jwtUsable(jwt); }
    @Override public Map<String, Object> discover(String issuer) { return oauth.discover(issuer); }
    @Override public Map<String, Object> clientCredentials(Map<String, Object> config) { return oauth.clientCredentials(config); }
}
