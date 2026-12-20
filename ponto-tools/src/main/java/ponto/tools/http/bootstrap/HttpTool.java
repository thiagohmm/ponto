package ponto.tools.http.bootstrap;

import ponto.tools.bootstrap.AwakeGuard;
import ponto.tools.http.adapter.in.web.HttpRoutes;
import ponto.tools.http.adapter.in.web.MonitorRoutes;
import ponto.tools.http.adapter.out.http.HttpExecutor;
import ponto.tools.http.adapter.out.http.RemoteSync;
import ponto.tools.http.domain.HttpModels;
import ponto.tools.http.adapter.out.os.IdleMouse;
import ponto.tools.http.adapter.out.os.KeepScreenOn;
import ponto.tools.http.adapter.out.os.Wsl;
import ponto.tools.http.adapter.out.storage.CollectionStore;
import ponto.tools.shared.adapter.in.web.JsonMap;
import ponto.tools.shared.adapter.in.web.SecurityGuard;
import ponto.tools.shared.adapter.in.web.TokenUtil;

import io.javalin.Javalin;
import io.javalin.http.staticfiles.Location;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Local HTTP client. Binds only to 127.0.0.1 so requests leave from this machine.
 *
 *   java -jar ponto-http.jar
 *   java -jar ponto-http.jar --port=1984
 *   java -jar ponto-http.jar --no-open
 *   java -jar ponto-http.jar --no-keep-screen-on
 *   java -jar ponto-http.jar --no-teams-idle
 *
 * Requires Java 17 or newer (through Java 25+). Works on WSL2 (opens the Windows
 * browser and can map localhost → Windows host for destination APIs). On Windows
 * and WSL2, keeps the screen and system awake while running, and keeps Teams
 * available by jiggling the mouse for 3 seconds whenever the mouse has been
 * idle for 2 minutes (no clicks, cursor restored afterwards).
 */
public final class HttpTool {

    public static final int DEFAULT_PORT = 1984;

    public static void main(String[] args) {
        int port = DEFAULT_PORT;
        boolean openBrowser = true;
        boolean keepScreenEnabled = true;
        boolean teamsIdleEnabled = true;
        long maxBytes = HttpExecutor.DEFAULT_MAX_BYTES;
        for (String a : args) {
            if (a.startsWith("--port=")) {
                try {
                    port = Integer.parseInt(a.substring("--port=".length()).trim());
                } catch (NumberFormatException e) {
                    System.err.println("Porta inválida: " + a);
                    System.exit(2);
                    return;
                }
            } else if (a.equals("--no-open")) {
                openBrowser = false;
            } else if (a.equals("--no-keep-screen-on")) {
                keepScreenEnabled = false;
            } else if (a.equals("--no-teams-idle")) {
                teamsIdleEnabled = false;
            } else if (a.startsWith("--max-bytes=")) {
                try {
                    maxBytes = Long.parseLong(a.substring("--max-bytes=".length()).trim());
                    if (maxBytes < 1024 || maxBytes > HttpExecutor.MAX_ALLOWED_BYTES) {
                        System.err.println("--max-bytes fora do intervalo 1024–" + HttpExecutor.MAX_ALLOWED_BYTES + ".");
                        System.exit(2);
                        return;
                    }
                } catch (NumberFormatException e) {
                    System.err.println("--max-bytes inválido: " + a);
                    System.exit(2);
                    return;
                }
            } else if (a.equals("--help") || a.equals("-h")) {
                System.out.println("""
                        ponto-http — cliente HTTP local (Java 17+)

                        usage
                          java -jar ponto-http.jar
                          java -jar ponto-http.jar --port=1984
                          java -jar ponto-http.jar --no-open
                          java -jar ponto-http.jar --no-keep-screen-on
                          java -jar ponto-http.jar --no-teams-idle
                          java -jar ponto-http.jar --max-bytes=8388608

                        Abra http://127.0.0.1:<porta> no navegador.
                        Cada resposta é lida em streaming e limitada a --max-bytes (padrão 8 MB);
                        corpos maiores são truncados e marcados como truncated.
                        No Windows/WSL2, mantém a tela ligada enquanto o servidor roda
                        (restaura automaticamente ao encerrar com Ctrl+C).
                        No Windows/WSL2, quando o mouse está parado por 2 minutos, o
                        cursor é mexido por 3 segundos (sem cliques, sem desviar da
                        posição original) para manter o Teams disponível; o efeito
                        se repete a cada 2 minutos de inatividade (Ctrl+C interrompe).
                        Use --no-teams-idle para desativar.
                        No WSL2, o browser do Windows é aberto automaticamente e
                        localhost nas URLs de destino pode ser mapeado para o host Windows.
                        """);
                return;
            }
        }
        if (port < 1 || port > 65535) {
            System.err.println("Porta fora do intervalo 1–65535.");
            System.exit(2);
            return;
        }

        start(port, openBrowser, keepScreenEnabled, teamsIdleEnabled, maxBytes);
    }

    /**
     * Boots the HTTP server. Does not exit the JVM on failure — the caller
     * ({@link ponto.tools.PontoTools}) handles startup errors and keeps either
     * tool alive on its own.
     */
    public static void start(int port, boolean openBrowser, boolean keepScreenEnabled,
                             boolean teamsIdleEnabled, long maxBytes) {
        start(port, openBrowser, keepScreenEnabled, teamsIdleEnabled, maxBytes, null, null);
    }

    /**
     * Boots the HTTP server with helpers owned elsewhere (see
     * {@link ponto.tools.bootstrap.AwakeGuard}) so the same instances serve the
     * process lifecycle and the {@code /api/keep-screen-on} endpoints.
     */
    public static void start(int port, boolean openBrowser, boolean keepScreenEnabled,
                             boolean teamsIdleEnabled, long maxBytes,
                             KeepScreenOn sharedKeepScreenOn, IdleMouse sharedIdleMouse) {
        // Screen/system stay awake from the very first instruction: this must not
        // wait for the server to bind, for the browser, or for any network I/O.
        // When the helpers are shared, their owner (PontoTools/AwakeGuard) already
        // started them and owns the shutdown hook — don't register a second one.
        boolean owned = sharedKeepScreenOn == null || sharedIdleMouse == null;
        AwakeGuard guard = owned
                ? new AwakeGuard(keepScreenEnabled, teamsIdleEnabled)
                : new AwakeGuard(sharedKeepScreenOn, sharedIdleMouse, keepScreenEnabled, teamsIdleEnabled);
        if (owned) {
            guard.registerShutdownHook();
            guard.start();
        }

        String windowsHost = Wsl.windowsHostIp();
        String token = TokenUtil.generate();
        CollectionStore collection = CollectionStore.defaultStore();
        RemoteSync remote = new RemoteSync(collection.path().getParent());
        KeepScreenOn keepScreenOn = guard.keepScreenOn();
        Map<String, Object> env = new LinkedHashMap<>();
        env.put("wsl", Wsl.isWsl());
        env.put("windowsHost", windowsHost == null ? "" : windowsHost);
        env.put("dataPath", collection.path().toString());
        env.put("defaultRemoteUrl", RemoteSync.DEFAULT_URL);
        env.put("keepScreenOnSupported", keepScreenOn.isSupported());

        Javalin app = Javalin.create(cfg -> {
            cfg.showJavalinBanner = false;
            cfg.jsonMapper(new JsonMap());
            cfg.jetty.modifyHttpConfiguration(http -> http.setSendServerVersion(false));
            cfg.staticFiles.add(s -> {
                s.hostedPath = "/";
                s.directory = "/http-ui";
                s.location = Location.CLASSPATH;
                s.headers = Map.of("Cache-Control", "no-store");
            });
        });

        var toolApp = new HttpToolApplication(collection, remote, windowsHost, keepScreenOn, maxBytes, null, null);
        var routes = new HttpRoutes(toolApp);
        routes.register(app);
        routes.registerCallback(app);
        var monitorRoutes = new MonitorRoutes(toolApp);
        monitorRoutes.register(app);
        app.get("/api/env", ctx -> ctx.json(env));

        // Backend availability scheduler — runs even with the browser closed.
        // Starts before the server binds and stops gracefully on shutdown.
        toolApp.scheduler().start();
        app.events(events -> events.serverStopped(() -> toolApp.scheduler().stop()));

        // Serve the SPA shell with the per-process token embedded — the token is
        // never sent as a URL parameter or cookie, and is only available to a
        // browser that has the page in memory. Every /api/* call must present it.
        app.get("/", ctx -> {
            try (var in = HttpTool.class.getResourceAsStream("/http-ui/index.html")) {
                if (in == null) { ctx.status(500).result("index.html ausente no pacote."); return; }
                String html = new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
                html = html.replace("/*__PONTO_TOKEN__*/",
                        "window.__PONTO_TOKEN__='" + token + "';");
                ctx.contentType("text/html").result(html);
            } catch (java.io.IOException e) {
                ctx.status(500).result("Erro ao servir a interface.");
            }
        });

        // CSRF/token guard — see SecurityGuard.
        final int boundPort = port;
        app.before(ctx -> {
            var verdict = SecurityGuard.check(ctx.header("Host"), ctx.header("Origin"),
                    ctx.path(), ctx.header("X-Ponto-Token"), token, boundPort);
            if (!verdict.ok()) {
                ctx.status(403).json(Map.of("error", verdict.error())).skipRemainingHandlers();
            }
        });

        // The remote server is optional: never block startup on it. The server
        // binds first, then a background thread pulls the shared collection and
        // the tool keeps working with the local cache when it is unreachable.
        HttpModels.RemoteConfig remoteCfg = remote.loadConfig();
        if (remote.configured(remoteCfg)) {
            Thread pull = new Thread(() -> {
                try {
                    Map<String, Object> pulled = remote.pull(remoteCfg);
                    collection.save(pulled);
                    System.out.println("Collection baixada de " + remoteCfg.url());
                } catch (Exception e) {
                    System.err.println("Aviso: sync remota indisponível ("
                            + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage())
                            + ") — seguindo com o cache local.");
                }
            }, "remote-sync-init");
            pull.setDaemon(true);
            pull.start();
        }

        app.exception(IllegalArgumentException.class, (e, ctx) ->
                ctx.status(400).json(Map.of("error", e.getMessage() == null ? "Requisição inválida." : e.getMessage())));
        app.exception(Exception.class, (e, ctx) ->
                ctx.status(500).json(Map.of("error", e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage())));

        // Bind loopback only — never expose on the LAN by default.
        // WSL2 localhost forwarding makes Windows browsers reach this address.
        try {
            app.start("127.0.0.1", port);
        } catch (Exception e) {
            throw new IllegalStateException("Não foi possível abrir a porta " + port + ": " + e.getMessage());
        }

        String url = "http://127.0.0.1:" + port;
        System.out.println("ponto-http pronto em " + url);
        System.out.println("Cache local: " + collection.path());
        System.out.println("Fonte remota (DB): " + remoteCfg.url() + " · sync "
                + (remote.configured(remoteCfg) ? "em background (não bloqueia)" : "desligado (configure na UI)"));
        if (Wsl.isWsl()) {
            System.out.println("WSL detectado — use o browser do Windows em " + url);
            if (windowsHost != null) {
                System.out.println("Host Windows (para APIs em localhost no Windows): " + windowsHost);
            }
        }

        System.out.println("Ctrl+C para sair.");

        if (openBrowser) {
            if (Wsl.isWsl()) {
                if (!Wsl.openWindowsBrowser(url)) {
                    System.out.println("Abra manualmente: " + url);
                }
            }
        }
    }

    private HttpTool() { }
}
