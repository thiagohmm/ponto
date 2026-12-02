package ponto.tools.http.application.usecase;

import ponto.tools.http.application.port.in.ManageKeychainSecretUseCase;
import ponto.tools.http.application.port.in.SendHttpRequestUseCase;
import ponto.tools.http.application.port.out.HttpClientPort;
import ponto.tools.http.application.port.out.OAuth2Port;
import ponto.tools.http.domain.HttpModels;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public final class SendHttpRequestInteractor implements SendHttpRequestUseCase {
    private final HttpClientPort httpClient;
    private final OAuth2Port oauth;
    private final ManageKeychainSecretUseCase secrets;
    private final String windowsHost;
    private final long defaultMaxBytes;

    public SendHttpRequestInteractor(HttpClientPort httpClient, OAuth2Port oauth,
                                     ManageKeychainSecretUseCase secrets,
                                     String windowsHost, long defaultMaxBytes) {
        this.httpClient = httpClient;
        this.oauth = oauth;
        this.secrets = secrets;
        this.windowsHost = (windowsHost == null || windowsHost.isBlank()) ? null : windowsHost;
        this.defaultMaxBytes = defaultMaxBytes;
    }

    @Override public long defaultMaxBytes() { return defaultMaxBytes; }

    @Override
    public SendResult execute(SendCommand cmd) {
        String url = cmd.url();
        String resolved = url;
        String mappedFrom = null;
        if (cmd.mapWindowsHost() && windowsHost != null) {
            String mapped = rewriteLocalhost(url, windowsHost);
            if (mapped != null && !mapped.equals(url)) {
                resolved = mapped;
                mappedFrom = url;
            }
        }
        resolved = secrets.resolveSecrets(resolved, cmd.secretKeys());
        List<HttpModels.Header> headers = new ArrayList<>();
        if (cmd.headers() != null) {
            for (HttpModels.Header h : cmd.headers()) {
                headers.add(new HttpModels.Header(h.name(), secrets.resolveSecrets(h.value(), cmd.secretKeys())));
            }
        }
        String body = secrets.resolveSecrets(cmd.body() == null ? "" : cmd.body(), cmd.secretKeys());

        String oauthConnId = cmd.oauthConnectionId();
        boolean useOAuth = oauthConnId != null && !oauthConnId.isBlank();
        if (useOAuth) {
            String token;
            try { token = oauth.accessToken(oauthConnId); }
            catch (Exception e) { throw new IllegalArgumentException("Falha no OAuth2: " + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage())); }
            if (token == null || token.isBlank()) {
                throw new IllegalArgumentException("OAuth2 não conectado ou refresh falhou. Reconecte a conexão.");
            }
            headers = withOAuthBearer(headers, token);
        }

        long maxBytes = cmd.maxBytes() > 0 ? cmd.maxBytes() : defaultMaxBytes;
        HttpModels.HttpResponse res = httpClient.send(new HttpModels.HttpRequest(
                cmd.method(), resolved, headers, body, cmd.followRedirects(), cmd.timeoutSeconds(), maxBytes));

        if (useOAuth && res.status() == 401) {
            String fresh;
            try { fresh = oauth.refresh(oauthConnId); }
            catch (Exception e) { throw new IllegalArgumentException("Falha ao renovar token OAuth2: " + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage())); }
            if (fresh != null && !fresh.isBlank()) {
                headers = withOAuthBearer(headers, fresh);
                res = httpClient.send(new HttpModels.HttpRequest(
                        cmd.method(), resolved, headers, body, cmd.followRedirects(), cmd.timeoutSeconds(), maxBytes));
            }
        }

        Map<String, Object> jwtHeader = null;
        Map<String, Object> jwtPayload = null;
        if (useOAuth && oauth.connected(oauthConnId)) {
            String tok = oauth.accessToken(oauthConnId);
            if (tok != null) {
                jwtHeader = oauth.jwtHeader(tok);
                jwtPayload = oauth.jwtPayload(tok);
            }
        }
        return new SendResult(res, resolved, mappedFrom, maxBytes, jwtHeader, jwtPayload);
    }

    private static List<HttpModels.Header> withOAuthBearer(List<HttpModels.Header> headers, String token) {
        List<HttpModels.Header> out = new ArrayList<>();
        for (HttpModels.Header h : headers) {
            if (h != null && h.name() != null && h.name().equalsIgnoreCase("authorization")) continue;
            out.add(h);
        }
        out.add(new HttpModels.Header("Authorization", "Bearer " + token));
        return out;
    }

    private static String rewriteLocalhost(String rawUrl, String hostIp) {
        try {
            URI u = URI.create(rawUrl);
            String host = u.getHost();
            if (host == null) return rawUrl;
            if (host.equalsIgnoreCase("localhost") || host.equals("127.0.0.1")) {
                return new URI(u.getScheme(), u.getUserInfo(), hostIp, u.getPort(),
                        u.getRawPath(), u.getRawQuery(), u.getRawFragment()).toString();
            }
            return rawUrl;
        } catch (Exception e) {
            return rawUrl;
        }
    }
}
