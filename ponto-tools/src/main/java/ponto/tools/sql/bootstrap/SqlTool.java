package ponto.tools.sql.bootstrap;

import ponto.tools.shared.adapter.in.web.JsonMap;
import ponto.tools.shared.adapter.in.web.SecurityGuard;
import ponto.tools.shared.adapter.in.web.TokenUtil;
import ponto.tools.sql.adapter.in.web.SqlRoutes;
import ponto.tools.sql.adapter.out.storage.SqlStore;

import io.javalin.Javalin;
import io.javalin.http.staticfiles.Location;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Local SQL client. Binds only to 127.0.0.1 so connections leave from this machine.
 *
 *   java -jar ponto-sql.jar
 *   java -jar ponto-sql.jar --port=1990
 *   java -jar ponto-sql.jar --no-open
 *
 * Requires Java 17 or newer. The web UI is served from the bundled React build.
 */
public final class SqlTool {

    public static final int DEFAULT_PORT = 1990;

    public static void main(String[] args) {
        int port = DEFAULT_PORT;
        boolean openBrowser = true;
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
            } else if (a.equals("--help") || a.equals("-h")) {
                System.out.println("""
                        ponto-sql — cliente SQL local (Java 17+)

                        usage
                          java -jar ponto-sql.jar
                          java -jar ponto-sql.jar --port=1990
                          java -jar ponto-sql.jar --no-open

                        Suporte a Oracle, PostgreSQL, MySQL e SQL Server via JDBC.
                        Credenciais ficam no keychain do sistema.
                        """);
                return;
            }
        }
        if (port < 1 || port > 65535) {
            System.err.println("Porta fora do intervalo 1–65535.");
            System.exit(2);
            return;
        }

        start(port, openBrowser);
    }

    /**
     * Boots the SQL server. Does not exit the JVM on failure — the caller
     * ({@link ponto.tools.PontoTools}) handles startup errors.
     */
    public static void start(int port, boolean openBrowser) {
        String token = TokenUtil.generate();
        SqlStore store = SqlStore.defaultStore();
        Map<String, Object> env = new LinkedHashMap<>();
        env.put("dataPath", store.path().toString());
        env.put("defaultPort", DEFAULT_PORT);

        Javalin app = Javalin.create(cfg -> {
            cfg.showJavalinBanner = false;
            cfg.jsonMapper(new JsonMap());
            cfg.jetty.modifyHttpConfiguration(http -> http.setSendServerVersion(false));
            cfg.staticFiles.add(s -> {
                s.hostedPath = "/";
                s.directory = "/webapp";
                s.location = Location.CLASSPATH;
                s.headers = Map.of("Cache-Control", "no-store");
            });
        });

        var routes = new SqlRoutes(new SqlToolApplication(store));
        routes.register(app);
        app.get("/api/env", ctx -> ctx.json(env));

        // Serve the SPA shell with the per-process token embedded — the token is
        // never sent as a URL parameter or cookie, and is only available to a
        // browser that has the page in memory. Every /api/* call must present it.
        app.get("/", ctx -> {
            try (var in = SqlTool.class.getResourceAsStream("/webapp/index.html")) {
                if (in == null) { ctx.status(500).result("index.html ausente no pacote."); return; }
                String html = new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
                html = html.replace("/*__PONTO_TOKEN__*/",
                        "window.__PONTO_TOKEN__='" + token + "';");
                ctx.contentType("text/html").result(html);
            } catch (java.io.IOException e) {
                ctx.status(500).result("Erro ao servir a interface.");
            }
        });

        // SPA fallback: unknown paths without a file extension serve the shell
        app.exception(io.javalin.http.NotFoundResponse.class, (e, ctx) -> {
            String path = ctx.path();
            if (path.startsWith("/api/")) {
                ctx.status(404).json(Map.of("error", "Rota não encontrada."));
                return;
            }
            if (path.contains(".")) {
                ctx.status(404).result("Não encontrado.");
                return;
            }
            try (var in = SqlTool.class.getResourceAsStream("/webapp/index.html")) {
                if (in == null) { ctx.status(500).result("index.html ausente."); return; }
                String html = new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
                html = html.replace("/*__PONTO_TOKEN__*/",
                        "window.__PONTO_TOKEN__='" + token + "';");
                ctx.contentType("text/html").result(html);
            } catch (java.io.IOException ex) {
                ctx.status(500).result("Erro ao servir a interface.");
            }
        });

        final int boundPort = port;
        app.before(ctx -> {
            var verdict = SecurityGuard.check(ctx.header("Host"), ctx.header("Origin"),
                    ctx.path(), ctx.header("X-Ponto-Token"), token, boundPort);
            if (!verdict.ok()) {
                ctx.status(403).json(Map.of("error", verdict.error())).skipRemainingHandlers();
            }
        });

        app.exception(IllegalArgumentException.class, (e, ctx) ->
                ctx.status(400).json(Map.of("error", e.getMessage() == null ? "Requisição inválida." : e.getMessage())));
        app.exception(Exception.class, (e, ctx) ->
                ctx.status(500).json(Map.of("error", e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage())));

        try {
            app.start("127.0.0.1", port);
        } catch (Exception e) {
            throw new IllegalStateException("Não foi possível abrir a porta " + port + ": " + e.getMessage());
        }

        String url = "http://127.0.0.1:" + port;
        System.out.println("ponto-sql pronto em " + url);
        System.out.println("Cache local: " + store.path());
        System.out.println("Ctrl+C para sair.");

        if (openBrowser) {
            String os = System.getProperty("os.name", "").toLowerCase();
            try {
                ProcessBuilder pb;
                if (os.contains("mac")) pb = new ProcessBuilder("open", url);
                else if (os.contains("win")) pb = new ProcessBuilder("cmd", "/c", "start", url);
                else pb = new ProcessBuilder("xdg-open", url);
                pb.start();
            } catch (Exception e) {
                System.out.println("Abra manualmente: " + url);
            }
        }
    }

    private SqlTool() { }
}
