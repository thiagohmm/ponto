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
    private final ponto.tools.http.application.port.out.JsonPort json;

    public SendHttpRequestInteractor(HttpClientPort httpClient, OAuth2Port oauth,
                                     ManageKeychainSecretUseCase secrets,
                                     String windowsHost, long defaultMaxBytes) {
        this(httpClient, oauth, secrets, windowsHost, defaultMaxBytes, null);
    }

    public SendHttpRequestInteractor(HttpClientPort httpClient, OAuth2Port oauth,
                                     ManageKeychainSecretUseCase secrets,
                                     String windowsHost, long defaultMaxBytes,
                                     ponto.tools.http.application.port.out.JsonPort json) {
        this.httpClient = httpClient;
        this.oauth = oauth;
        this.secrets = secrets;
        this.windowsHost = (windowsHost == null || windowsHost.isBlank()) ? null : windowsHost;
        this.defaultMaxBytes = defaultMaxBytes;
        this.json = json;
    }

    @Override public long defaultMaxBytes() { return defaultMaxBytes; }

    @Override
    public boolean cancel(String requestId) {
        return httpClient.cancel(requestId);
    }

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
        List<HttpModels.Header> finalHeaders = withAwsSigHeaders(cmd, resolved, headers, body);
        HttpModels.HttpResponse res = httpClient.send(new HttpModels.HttpRequest(
                cmd.method(), resolved, finalHeaders, body, cmd.followRedirects(), cmd.timeoutSeconds(), maxBytes,
                null, null, cmd.files(), cmd.requestId(), cmd.tls(), cmd.proxy(), cmd.cookieJarId(), cmd.saveTo()));

        if (useOAuth && res.status() == 401) {
            String fresh;
            try { fresh = oauth.refresh(oauthConnId); }
            catch (Exception e) { throw new IllegalArgumentException("Falha ao renovar token OAuth2: " + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage())); }
            if (fresh != null && !fresh.isBlank()) {
                finalHeaders = withOAuthBearer(withAwsSigHeaders(cmd, resolved, finalHeaders, body), fresh);
                res = httpClient.send(new HttpModels.HttpRequest(
                        cmd.method(), resolved, finalHeaders, body, cmd.followRedirects(), cmd.timeoutSeconds(), maxBytes,
                        null, null, cmd.files(), cmd.requestId(), cmd.tls(), cmd.proxy(), cmd.cookieJarId(), cmd.saveTo()));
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
        return new SendResult(res, resolved, mappedFrom, maxBytes, jwtHeader, jwtPayload,
                ponto.tools.http.domain.Extracts.apply(cmd.extracts(), res,
                        text -> ponto.tools.http.application.port.out.JsonPort.safeParse(json, text)));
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

    /** Adds AWS SigV4 headers when the command carries aws config (Fase 5). */
    private List<HttpModels.Header> withAwsSigHeaders(SendCommand cmd, String url,
                                                      List<HttpModels.Header> headers, String body) {
        HttpModels.HttpExecutorAws aws = cmd.aws();
        if (aws == null) return headers;
        String akid = secrets.resolveSecrets(aws.accessKeyId(), cmd.secretKeys());
        String secret = secrets.resolveSecrets(aws.secretAccessKey(), cmd.secretKeys());
        String session = aws.sessionToken() == null ? null : secrets.resolveSecrets(aws.sessionToken(), cmd.secretKeys());
        var sig = ponto.tools.http.domain.AwsSigV4Signer.sign(
                cmd.method(), url, headers,
                body == null ? new byte[0] : body.getBytes(java.nio.charset.StandardCharsets.UTF_8),
                aws.service(), aws.region(),
                new ponto.tools.http.domain.AwsSigV4Signer.Credentials(akid, secret, session));
        List<HttpModels.Header> out = new ArrayList<>();
        for (HttpModels.Header h : headers) {
            if (h != null && h.name() != null
                    && (h.name().equalsIgnoreCase("authorization") || h.name().equalsIgnoreCase("x-amz-date")
                        || h.name().equalsIgnoreCase("x-amz-content-sha256") || h.name().equalsIgnoreCase("x-amz-security-token"))) continue;
            out.add(h);
        }
        out.add(new HttpModels.Header("Authorization", sig.authorization()));
        out.add(new HttpModels.Header("X-Amz-Date", sig.amzDate()));
        out.add(new HttpModels.Header("X-Amz-Content-SHA256", sig.contentSha256()));
        if (sig.sessionToken() != null && !sig.sessionToken().isBlank()) {
            out.add(new HttpModels.Header("X-Amz-Security-Token", sig.sessionToken()));
        }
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
