package ponto.tools.http.adapter.out.http;

import org.apache.hc.client5.http.classic.methods.HttpUriRequestBase;
import org.apache.hc.client5.http.config.RequestConfig;
import org.apache.hc.client5.http.entity.mime.MultipartEntityBuilder;
import org.apache.hc.client5.http.impl.LaxRedirectStrategy;
import org.apache.hc.client5.http.impl.classic.HttpClientBuilder;
import org.apache.hc.client5.http.impl.classic.HttpClients;
import org.apache.hc.client5.http.impl.io.PoolingHttpClientConnectionManagerBuilder;
import org.apache.hc.client5.http.io.HttpClientConnectionManager;
import org.apache.hc.client5.http.protocol.RedirectStrategy;
import org.apache.hc.client5.http.ssl.DefaultClientTlsStrategy;
import org.apache.hc.core5.http.ClassicHttpResponse;
import org.apache.hc.core5.http.ContentType;
import org.apache.hc.core5.http.HttpEntity;
import org.apache.hc.core5.http.HttpHost;
import org.apache.hc.core5.http.io.entity.ByteArrayEntity;
import org.apache.hc.core5.util.Timeout;

import ponto.tools.http.application.port.out.HttpClientPort;
import ponto.tools.http.domain.HttpModels;

import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.TrustManagerFactory;
import javax.net.ssl.X509TrustManager;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.Socket;
import java.net.URI;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Sends HTTP requests from this machine via Apache HttpClient 5.
 *
 * Clients are pooled and reused per configuration (proxy/TLS/redirect policy);
 * elapsed time is measured after the full body is read; read failures are
 * reported as errors instead of silently succeeding; binary bodies (upload and
 * multipart) are supported; in-flight requests can be cancelled by aborting
 * their socket.
 */
public final class HttpExecutor implements HttpClientPort {

    public record Header(String name, String value) { }

    /** One file part of a multipart/form-data body. */
    public record FilePart(String name, String filename, String contentType, String base64) { }

    /** mTLS/trust configuration for one client (Fase 4). Nulls = JVM defaults. */
    public record TlsOptions(
            String trustStorePath,
            String trustStorePassword,
            String keyStorePath,
            String keyStorePassword,
            boolean allowAllCertificates
    ) {
        public static TlsOptions none() { return new TlsOptions(null, null, null, null, false); }
        public boolean isEmpty() {
            return isBlank(trustStorePath) && isBlank(keyStorePath) && !allowAllCertificates;
        }
    }

    /** Proxy configuration for one client (Fase 4). Null = no proxy. */
    public record ProxyOptions(String host, int port, String username, String password) {
        public boolean isEmpty() { return host == null || host.isBlank() || port <= 0; }
    }

    public static final long DEFAULT_MAX_BYTES = 8L * 1024 * 1024;
    public static final long MAX_ALLOWED_BYTES = 64L * 1024 * 1024;

    public record Request(
            String method,
            String url,
            List<Header> headers,
            String body,
            boolean followRedirects,
            int timeoutSeconds,
            long maxBytes,
            String bodyBase64,
            String contentType,
            List<FilePart> files,
            String requestId,
            TlsOptions tls,
            ProxyOptions proxy,
            String cookieJarId,
            String saveTo
    ) {
        public Request(String method, String url, List<Header> headers, String body,
                       boolean followRedirects, int timeoutSeconds) {
            this(method, url, headers, body, followRedirects, timeoutSeconds, DEFAULT_MAX_BYTES,
                    null, null, null, null, null, null, null);
        }

        public Request(String method, String url, List<Header> headers, String body,
                       boolean followRedirects, int timeoutSeconds, long maxBytes) {
            this(method, url, headers, body, followRedirects, timeoutSeconds, maxBytes,
                    null, null, null, null, null, null, null);
        }

        public Request(String method, String url, List<Header> headers, String body,
                       boolean followRedirects, int timeoutSeconds, long maxBytes, String bodyBase64,
                       String contentType, List<FilePart> files, String requestId,
                       TlsOptions tls, ProxyOptions proxy) {
            this(method, url, headers, body, followRedirects, timeoutSeconds, maxBytes, bodyBase64,
                    contentType, files, requestId, tls, proxy, null);
        }

        public Request(String method, String url, List<Header> headers, String body,
                       boolean followRedirects, int timeoutSeconds, long maxBytes, String bodyBase64,
                       String contentType, List<FilePart> files, String requestId,
                       TlsOptions tls, ProxyOptions proxy, String cookieJarId) {
            this(method, url, headers, body, followRedirects, timeoutSeconds, maxBytes, bodyBase64,
                    contentType, files, requestId, tls, proxy, cookieJarId, null);
        }
    }

    public record Response(
            int status,
            String statusText,
            List<Header> headers,
            String body,
            boolean bodyBase64,
            String contentType,
            long elapsedMs,
            String error,
            boolean truncated,
            long truncatedBytes,
            long bodyBytes,
            String savedTo
    ) {
        public Response(int status, String statusText, List<Header> headers, String body,
                       boolean bodyBase64, String contentType, long elapsedMs, String error) {
            this(status, statusText, headers, body, bodyBase64, contentType, elapsedMs, error, false, 0,
                    body == null ? 0 : (bodyBase64
                            ? Base64.getDecoder().decode(body).length
                            : body.getBytes(StandardCharsets.UTF_8).length), null);
        }

        public Response(int status, String statusText, List<Header> headers, String body,
                       boolean bodyBase64, String contentType, long elapsedMs, String error,
                       boolean truncated, long truncatedBytes, long bodyBytes) {
            this(status, statusText, headers, body, bodyBase64, contentType, elapsedMs, error,
                    truncated, truncatedBytes, bodyBytes, null);
        }
    }

    /** Client cache key: one pooled client per (redirect policy, TLS, proxy) triple. */
    record ClientKey(boolean followRedirects, TlsOptions tls, ProxyOptions proxy) { }

    private final ConcurrentHashMap<ClientKey, org.apache.hc.client5.http.classic.HttpClient> clients =
            new ConcurrentHashMap<>();
    /** Per-environment/per-connection cookie jars (Fase 5). */
    private final ConcurrentHashMap<String, org.apache.hc.client5.http.cookie.BasicCookieStore> cookieJars =
            new ConcurrentHashMap<>();
    /** Socket of each in-flight request, keyed by requestId — for real cancellation. */
    private final ConcurrentHashMap<String, Socket> socketsByRequest = new ConcurrentHashMap<>();
    /** Request id owned by the thread that currently runs send() (socket factory hook). */
    private final ThreadLocal<String> currentRequest = new ThreadLocal<>();
    private final Set<String> cancelled = ConcurrentHashMap.newKeySet();

    public HttpExecutor() { }

    /** Test hook. */
    HttpExecutor(ConcurrentHashMap<ClientKey, org.apache.hc.client5.http.classic.HttpClient> clients) {
        this.clients.putAll(clients);
    }

    java.util.Map<String, Socket> inFlightDebug() { return java.util.Map.copyOf(socketsByRequest); }

    /**
     * Cancels an in-flight request registered under {@code requestId}: closes its
     * socket, which aborts a blocked connect/read on the request thread.
     */
    public boolean cancel(String requestId) {
        if (requestId == null || requestId.isBlank()) return false;
        // Always record the cancellation: the request may not have registered
        // its socket yet (DNS, connect, TLS). The request-start check below
        // aborts it before any I/O.
        cancelled.add(requestId);
        Socket s = socketsByRequest.get(requestId);
        if (s == null) return true;
        try {
            s.close();
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    public Response send(Request req) {
        long t0 = System.nanoTime();
        ClassicHttpResponse res = null;
        try {
            if (req == null || req.url() == null || req.url().isBlank()) {
                return fail(t0, "URL obrigatória.");
            }
            String method = req.method() == null || req.method().isBlank()
                    ? "GET" : req.method().trim().toUpperCase(Locale.ROOT);
            URI uri = URI.create(req.url().trim());
            int timeout = req.timeoutSeconds() <= 0 ? 30 : Math.min(req.timeoutSeconds(), 300);
            long maxBytes = req.maxBytes() <= 0 ? DEFAULT_MAX_BYTES : Math.min(req.maxBytes(), MAX_ALLOWED_BYTES);

            HttpUriRequestBase hreq = new HttpUriRequestBase(method, uri);
            hreq.setConfig(RequestConfig.custom()
                    .setConnectTimeout(Timeout.ofSeconds(Math.min(timeout, 30)))
                    .setConnectionRequestTimeout(Timeout.ofSeconds(Math.min(timeout, 30)))
                    .setResponseTimeout(Timeout.ofSeconds(timeout))
                    .build());

            HttpEntity entity = buildEntity(req);
            if (entity != null) {
                hreq.setEntity(entity);
            }

            if (req.headers() != null) {
                for (Header h : req.headers()) {
                    if (h == null || h.name() == null || h.name().isBlank()) continue;
                    String name = h.name().trim();
                    if (isRestricted(name)) continue;
                    hreq.setHeader(name, h.value() == null ? "" : h.value());
                }
            }

            // Cookie jar per environment/connection (Fase 5): inject stored cookies.
            org.apache.hc.client5.http.cookie.BasicCookieStore jar =
                    req.cookieJarId() == null || req.cookieJarId().isBlank() ? null
                            : cookieJars.computeIfAbsent(req.cookieJarId(), k -> new org.apache.hc.client5.http.cookie.BasicCookieStore());
            if (jar != null && !jar.getCookies().isEmpty()) {
                String cookieHeader = jar.getCookies().stream()
                        .map(c -> c.getName() + "=" + c.getValue())
                        .reduce((a, b) -> a + "; " + b)
                        .orElse("");
                if (!cookieHeader.isBlank()) hreq.setHeader("Cookie", cookieHeader);
            }

            org.apache.hc.client5.http.classic.HttpClient client =
                    clientFor(new ClientKey(req.followRedirects(), req.tls(), req.proxy()));

            if (req.requestId() != null && !req.requestId().isBlank()) {
                currentRequest.set(req.requestId());
                if (cancelled.contains(req.requestId())) {
                    currentRequest.remove();
                    return fail(t0, "Requisição cancelada.");
                }
            }
            res = client.executeOpen(null, hreq, null);

            boolean truncated = false;
            long truncatedBytes = 0;
            long total = 0;
            long stored = 0;
            String readError = null;
            long limit = Math.max(1, maxBytes);
            boolean saveMode = req.saveTo() != null && !req.saveTo().isBlank();
            java.nio.file.Path savePath = null;
            java.io.OutputStream saveOut = null;
            if (saveMode) {
                savePath = java.nio.file.Paths.get(req.saveTo().trim());
                if (savePath.getParent() != null) java.nio.file.Files.createDirectories(savePath.getParent());
                saveOut = java.nio.file.Files.newOutputStream(savePath,
                        java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.TRUNCATE_EXISTING);
            }
            ByteArrayOutputStream buf = new ByteArrayOutputStream((int) Math.min(limit, 1 << 20));
            try (InputStream in = res.getEntity() == null
                    ? new InputStream() {
                        @Override public int read() { return -1; }
                    }
                    : res.getEntity().getContent()) {
                byte[] chunk = new byte[64 * 1024];
                int n;
                while ((n = in.read(chunk)) != -1) {
                    total += n;
                    long room = limit - (saveMode ? stored : buf.size());
                    if (room <= 0) { truncated = true; break; }
                    if (n > room) {
                        if (saveMode) saveOut.write(chunk, 0, (int) room);
                        else buf.write(chunk, 0, (int) room);
                        truncated = true;
                        break;
                    }
                    if (saveMode) saveOut.write(chunk, 0, n);
                    else buf.write(chunk, 0, n);
                    if (saveMode) stored += n;
                }
            } catch (IOException e) {
                boolean wasCancelled = req.requestId() != null && cancelled.contains(req.requestId());
                if (wasCancelled) {
                    readError = "Requisição cancelada.";
                } else {
                    readError = "Falha ao ler o corpo da resposta: "
                            + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
                }
            } finally {
                if (saveOut != null) {
                    try { saveOut.close(); } catch (IOException ignored) { }
                }
            }
            byte[] bytes = buf.toByteArray();
            long totalKnown = -1;
            org.apache.hc.core5.http.Header cl = res.getFirstHeader("Content-Length");
            if (cl != null) {
                try { totalKnown = Long.parseLong(cl.getValue().trim()); } catch (NumberFormatException ignored) { }
            }
            if (truncated) {
                truncatedBytes = Math.max(0, (totalKnown >= 0 ? totalKnown : total) - (saveMode ? stored : bytes.length));
            }
            long elapsedMs = (System.nanoTime() - t0) / 1_000_000L;

            List<Header> outHeaders = new ArrayList<>();
            for (org.apache.hc.core5.http.Header h : res.getHeaders()) {
                outHeaders.add(new Header(h.getName(), h.getValue()));
            }

            // Capture Set-Cookie into the jar for the next request (Fase 5).
            if (jar != null) {
                for (org.apache.hc.core5.http.Header h : res.getHeaders("Set-Cookie")) {
                    String parsed = parseSetCookie(h.getValue());
                    if (parsed != null) {
                        int eq = parsed.indexOf('=');
                        if (eq > 0) {
                            jar.addCookie(new org.apache.hc.client5.http.impl.cookie.BasicClientCookie(
                                    parsed.substring(0, eq).trim(), parsed.substring(eq + 1)));
                        }
                    }
                }
            }

            String contentTypeHeader = res.getFirstHeader("Content-Type") == null
                    ? "" : res.getFirstHeader("Content-Type").getValue();

            if (saveMode) {
                String reason0 = res.getReasonPhrase();
                String statusText0 = reason0 == null || reason0.isBlank() ? statusText(res.getCode()) : reason0;
                return new Response(
                        res.getCode(), statusText0, outHeaders, null, false, contentTypeHeader,
                        elapsedMs, readError, truncated, truncatedBytes, stored, savePath.toString());
            }

            boolean binary = looksBinary(contentTypeHeader, bytes);
            String body;
            if (binary) {
                body = Base64.getEncoder().encodeToString(bytes);
            } else {
                Charset cs = charsetFrom(contentTypeHeader);
                body = new String(bytes, cs);
            }

            String reason = res.getReasonPhrase();
            String statusText = reason == null || reason.isBlank() ? statusText(res.getCode()) : reason;

            return new Response(
                    res.getCode(),
                    statusText,
                    outHeaders,
                    body,
                    binary,
                    contentTypeHeader,
                    elapsedMs,
                    readError,
                    truncated,
                    truncatedBytes,
                    bytes.length,
                    null
            );
        } catch (IllegalArgumentException e) {
            return fail(t0, e.getMessage() == null ? "URL inválida." : e.getMessage());
        } catch (Exception e) {
            boolean wasCancelled = req != null && req.requestId() != null && cancelled.contains(req.requestId());
            String msg = wasCancelled ? "Requisição cancelada."
                    : (e.getMessage() == null || e.getMessage().isBlank() ? e.getClass().getSimpleName() : e.getMessage());
            return fail(t0, msg);
        } finally {
            if (req != null && req.requestId() != null && !req.requestId().isBlank()) {
                socketsByRequest.remove(req.requestId());
                cancelled.remove(req.requestId());
            }
            currentRequest.remove();
            if (res != null) {
                try {
                    res.close();
                } catch (IOException ignored) { }
            }
        }
    }

    /** Builds the request entity: multipart files > binary body > text body. */
    private HttpEntity buildEntity(Request req) {
        boolean hasFiles = req.files() != null && !req.files().isEmpty();
        boolean hasBinary = req.bodyBase64() != null && !req.bodyBase64().isBlank();
        String method = req.method() == null ? "GET" : req.method().toUpperCase(Locale.ROOT);
        boolean mutating = method.equals("POST") || method.equals("PUT") || method.equals("PATCH");
        if (!hasFiles && !hasBinary && !mutating
                && (req.body() == null || req.body().isEmpty())) {
            return null;
        }
        if (hasFiles) {
            MultipartEntityBuilder mb = MultipartEntityBuilder.create();
            for (FilePart f : req.files()) {
                if (f == null || f.base64() == null) continue;
                ContentType ct = f.contentType() == null || f.contentType().isBlank()
                        ? ContentType.APPLICATION_OCTET_STREAM
                        : ContentType.parse(f.contentType());
                String filename = f.filename() == null || f.filename().isBlank() ? f.name() : f.filename();
                mb.addBinaryBody(f.name(), Base64.getDecoder().decode(f.base64()), ct, filename);
            }
            return mb.build();
        }
        if (hasBinary) {
            byte[] data = Base64.getDecoder().decode(req.bodyBase64());
            ContentType ct = req.contentType() == null || req.contentType().isBlank()
                    ? ContentType.APPLICATION_OCTET_STREAM
                    : ContentType.parse(req.contentType());
            return new ByteArrayEntity(data, ct);
        }
        byte[] data = req.body() == null ? new byte[0] : req.body().getBytes(StandardCharsets.UTF_8);
        if (req.contentType() != null && !req.contentType().isBlank()) {
            return new ByteArrayEntity(data, ContentType.parse(req.contentType()));
        }
        return new ByteArrayEntity(data, null);
    }

    /** Returns (creating on demand) the pooled client for the given configuration. */
    org.apache.hc.client5.http.classic.HttpClient clientFor(ClientKey key) {
        return clients.computeIfAbsent(key, k -> {
            HttpClientBuilder b = HttpClients.custom()
                    .evictExpiredConnections()
                    // Our own per-environment cookie jars inject the Cookie header;
                    // HC5's built-in store would leak cookies across environments.
                    .disableCookieManagement()
                    .setConnectionManager(connectionManager(k))
                    .setRedirectStrategy(k.followRedirects()
                            ? new LaxRedirectStrategy()
                            : new RedirectStrategy() {
                                @Override
                                public boolean isRedirected(org.apache.hc.core5.http.HttpRequest request,
                                        org.apache.hc.core5.http.HttpResponse response,
                                        org.apache.hc.core5.http.protocol.HttpContext context) {
                                    return false; // never follow redirects
                                }

                                @Override
                                public java.net.URI getLocationURI(org.apache.hc.core5.http.HttpRequest request,
                                        org.apache.hc.core5.http.HttpResponse response,
                                        org.apache.hc.core5.http.protocol.HttpContext context) {
                                    return null;
                                }
                            });
            if (k.proxy() != null && !k.proxy().isEmpty()) {
                b.setRoutePlanner(new org.apache.hc.client5.http.impl.routing.DefaultProxyRoutePlanner(
                        new HttpHost(k.proxy().host(), k.proxy().port())));
            }
            return b.build();
        });
    }

    private HttpClientConnectionManager connectionManager(ClientKey key) {
        // Custom connection operator registers each new socket under the current
        // request id so cancel(requestId) can abort a blocked connect/read by
        // closing the socket on the request thread.
        PoolingHttpClientConnectionManagerBuilder cm = new PoolingHttpClientConnectionManagerBuilder() {
            @Override
            protected org.apache.hc.client5.http.io.HttpClientConnectionOperator createConnectionOperator(
                    org.apache.hc.client5.http.SchemePortResolver schemePortResolver,
                    org.apache.hc.client5.http.DnsResolver dnsResolver,
                    org.apache.hc.client5.http.ssl.TlsSocketStrategy tlsSocketStrategy) {
                java.util.Map<String, org.apache.hc.client5.http.ssl.TlsSocketStrategy> map =
                        tlsSocketStrategy == null
                                ? java.util.Map.of()
                                : java.util.Map.of("TLS", tlsSocketStrategy);
                org.apache.hc.core5.http.config.Lookup<org.apache.hc.client5.http.ssl.TlsSocketStrategy> lookup = map::get;
                return new org.apache.hc.client5.http.impl.io.DefaultHttpClientConnectionOperator(
                        schemePortResolver, dnsResolver, lookup) {

                    @Override
                    public void connect(org.apache.hc.client5.http.io.ManagedHttpClientConnection conn,
                            org.apache.hc.core5.http.HttpHost route, java.net.InetSocketAddress localAddress,
                            org.apache.hc.core5.util.TimeValue connectTimeout,
                            org.apache.hc.core5.http.io.SocketConfig socketConfig,
                            org.apache.hc.core5.http.protocol.HttpContext context) throws IOException {
                        super.connect(conn, route, localAddress, connectTimeout, socketConfig, context);
                        registerSocket(conn);
                    }

                    @Override
                    public void connect(org.apache.hc.client5.http.io.ManagedHttpClientConnection conn,
                            org.apache.hc.core5.http.HttpHost route, org.apache.hc.core5.net.NamedEndpoint localEndpoint,
                            java.net.InetSocketAddress remoteAddress, org.apache.hc.core5.util.Timeout connectTimeout,
                            org.apache.hc.core5.http.io.SocketConfig socketConfig, java.lang.Object attachment,
                            org.apache.hc.core5.http.protocol.HttpContext context) throws IOException {
                        super.connect(conn, route, localEndpoint, remoteAddress, connectTimeout, socketConfig, attachment, context);
                        registerSocket(conn);
                    }

                    private void registerSocket(org.apache.hc.client5.http.io.ManagedHttpClientConnection conn) {
                        String rid = currentRequest.get();
                        if (rid != null) {
                            java.net.Socket s = conn.getSocket();
                            if (s != null) socketsByRequest.put(rid, s);
                        }
                    }
                };
            }
        };
        if (key.tls() != null && !key.tls().isEmpty()) {
            try {
                cm.setTlsSocketStrategy(new DefaultClientTlsStrategy(buildSslContext(key.tls())));
            } catch (Exception e) {
                throw new IllegalArgumentException("Falha ao montar contexto TLS: "
                        + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()));
            }
        }
        return cm.build();
    }

    private static javax.net.ssl.SSLContext buildSslContext(TlsOptions tls) throws Exception {
        javax.net.ssl.SSLContext ctx = javax.net.ssl.SSLContext.getInstance("TLS");
        javax.net.ssl.KeyManager[] kms = null;
        javax.net.ssl.TrustManager[] tms = null;
        if (tls.keyStorePath() != null && !tls.keyStorePath().isBlank()) {
            String keyPath = PemConverter.resolve(tls.keyStorePath(), tls.keyStorePassword());
            KeyStore ks = KeyStore.getInstance(storeType(keyPath));
            try (InputStream in = Files.newInputStream(Path.of(keyPath))) {
                ks.load(in, password(tls.keyStorePassword()));
            }
            KeyManagerFactory kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
            kmf.init(ks, password(tls.keyStorePassword()));
            kms = kmf.getKeyManagers();
        }
        if (tls.trustStorePath() != null && !tls.trustStorePath().isBlank()) {
            String trustPath = PemConverter.resolve(tls.trustStorePath(), tls.trustStorePassword());
            KeyStore ts = KeyStore.getInstance(storeType(trustPath));
            try (InputStream in = Files.newInputStream(Path.of(trustPath))) {
                ts.load(in, password(tls.trustStorePassword()));
            }
            TrustManagerFactory tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
            tmf.init(ts);
            tms = tmf.getTrustManagers();
        } else if (tls.allowAllCertificates()) {
            // Explicit opt-in for self-signed lab environments.
            tms = new javax.net.ssl.TrustManager[] { new X509TrustManager() {
                @Override public void checkClientTrusted(X509Certificate[] chain, String authType) { }
                @Override public void checkServerTrusted(X509Certificate[] chain, String authType) { }
                @Override public X509Certificate[] getAcceptedIssuers() { return new X509Certificate[0]; }
            } };
        }
        ctx.init(kms, tms, null);
        return ctx;
    }

    private static char[] password(String p) {
        return p == null ? new char[0] : p.toCharArray();
    }

    private static String storeType(String path) {
        String p = path.toLowerCase(Locale.ROOT);
        if (p.endsWith(".jks")) return "JKS";
        return "PKCS12";
    }

    private static Response fail(long t0, String error) {
        long ms = (System.nanoTime() - t0) / 1_000_000L;
        return new Response(0, "", List.of(), "", false, "", ms, error);
    }

    private static boolean isRestricted(String name) {
        String n = name.toLowerCase(Locale.ROOT);
        return n.equals("host") || n.equals("content-length") || n.equals("connection")
                || n.equals("expect") || n.equals("upgrade") || n.equals("http2-settings");
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }

    /** Extracts `name=value` from a Set-Cookie header value. */
    private static String parseSetCookie(String value) {
        if (value == null || value.isBlank()) return null;
        String pair = value.split(";", 2)[0].trim();
        int eq = pair.indexOf('=');
        if (eq <= 0) return null;
        return pair;
    }

    private static boolean looksBinary(String contentType, byte[] bytes) {
        String ct = contentType == null ? "" : contentType.toLowerCase(Locale.ROOT);
        if (ct.contains("json") || ct.contains("text/") || ct.contains("xml")
                || ct.contains("javascript") || ct.contains("svg") || ct.contains("csv")) {
            return false;
        }
        if (ct.contains("octet-stream") || ct.contains("image/") || ct.contains("audio/")
                || ct.contains("video/") || ct.contains("zip") || ct.contains("pdf")) {
            return true;
        }
        int lim = Math.min(bytes.length, 512);
        for (int i = 0; i < lim; i++) {
            int b = bytes[i] & 0xff;
            if (b == 0) return true;
        }
        return false;
    }

    private static Charset charsetFrom(String contentType) {
        if (contentType == null) return StandardCharsets.UTF_8;
        String lower = contentType.toLowerCase(Locale.ROOT);
        int idx = lower.indexOf("charset=");
        if (idx < 0) return StandardCharsets.UTF_8;
        String cs = contentType.substring(idx + 8).trim();
        int semi = cs.indexOf(';');
        if (semi >= 0) cs = cs.substring(0, semi).trim();
        cs = cs.replace("\"", "");
        try {
            return Charset.forName(cs);
        } catch (Exception e) {
            return StandardCharsets.UTF_8;
        }
    }

    private static String statusText(int code) {
        return switch (code) {
            case 200 -> "OK";
            case 201 -> "Created";
            case 204 -> "No Content";
            case 301 -> "Moved Permanently";
            case 302 -> "Found";
            case 304 -> "Not Modified";
            case 400 -> "Bad Request";
            case 401 -> "Unauthorized";
            case 403 -> "Forbidden";
            case 404 -> "Not Found";
            case 405 -> "Method Not Allowed";
            case 500 -> "Internal Server Error";
            case 502 -> "Bad Gateway";
            case 503 -> "Service Unavailable";
            default -> "";
        };
    }

    /** Convenience: map headers from JSON-friendly structure. */
    public static List<Header> headersFromMap(Map<String, String> map) {
        if (map == null || map.isEmpty()) return List.of();
        List<Header> list = new ArrayList<>();
        map.forEach((k, v) -> list.add(new Header(k, v)));
        return list;
    }

    public static Map<String, String> headersToMap(List<Header> headers) {
        Map<String, String> map = new LinkedHashMap<>();
        if (headers == null) return map;
        for (Header h : headers) {
            if (h == null || h.name() == null) continue;
            map.put(h.name(), h.value());
        }
        return map;
    }

    @Override
    public HttpModels.HttpResponse send(HttpModels.HttpRequest req) {
        List<Header> hs = req.headers() == null ? List.of() : req.headers().stream().map(h -> new Header(h.name(), h.value())).toList();
        List<FilePart> files = req.files() == null ? null : req.files().stream()
                .map(f -> new FilePart(f.name(), f.filename(), f.contentType(), f.base64())).toList();
        TlsOptions tls = req.tls() == null ? null
                : new TlsOptions(req.tls().trustStorePath(), req.tls().trustStorePassword(),
                        req.tls().keyStorePath(), req.tls().keyStorePassword(), req.tls().allowAllCertificates());
        ProxyOptions proxy = req.proxy() == null || req.proxy().host() == null || req.proxy().host().isBlank()
                ? null
                : new ProxyOptions(req.proxy().host(), req.proxy().port(), req.proxy().username(), req.proxy().password());
        Response r = send(new Request(req.method(), req.url(), hs, req.body(), req.followRedirects(),
                req.timeoutSeconds(), req.maxBytes(), req.bodyBase64(), req.contentType(), files,
                req.requestId(), tls, proxy, req.cookieJarId(), req.saveTo()));
        List<HttpModels.Header> outH = r.headers() == null ? List.of() : r.headers().stream().map(h -> new HttpModels.Header(h.name(), h.value())).toList();
        return new HttpModels.HttpResponse(r.status(), r.statusText(), outH, r.body(), r.bodyBase64(),
                r.contentType(), r.elapsedMs(), r.error(), r.truncated(), r.truncatedBytes(), r.bodyBytes(), r.savedTo());
    }
}