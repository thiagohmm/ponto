package ponto.tools;

import ponto.tools.bootstrap.AwakeGuard;
import ponto.tools.http.bootstrap.HttpTool;
import ponto.tools.http.domain.HttpModels;
import ponto.tools.sql.bootstrap.SqlTool;

/**
 * Unified local tools launcher. Binds only to 127.0.0.1 so both tools leave
 * from this machine.
 *
 *   java -jar ponto-tools.jar
 *   java -jar ponto-tools.jar --port=1984 --sql-port=1990
 *   java -jar ponto-tools.jar --no-open
 *   java -jar ponto-tools.jar --no-http
 *   java -jar ponto-tools.jar --no-sql
 *
 * Runs both tools in the same JVM on two loopback ports:
 *   HTTP client — http://127.0.0.1:1984
 *   SQL client  — http://127.0.0.1:1990
 *
 * The "stay awake" helpers (screen always on, Teams idle jiggler) are owned by
 * the process, not by one tool: they are activated before either server starts
 * and are restored on exit, so they also apply when only the SQL client runs
 * (--no-http).
 *
 * Requires Java 17 or newer.
 */
public final class PontoTools {

    public static final int HTTP_DEFAULT_PORT = HttpTool.DEFAULT_PORT;
    public static final int SQL_DEFAULT_PORT = SqlTool.DEFAULT_PORT;

    public static void main(String[] args) {
        int httpPort = HTTP_DEFAULT_PORT;
        int sqlPort = SQL_DEFAULT_PORT;
        boolean openBrowser = true;
        boolean noHttp = false;
        boolean noSql = false;
        long maxBytes = HttpModels.DEFAULT_MAX_BYTES;
        boolean keepScreenEnabled = true;
        boolean teamsIdleEnabled = true;

        for (String a : args) {
            if (a.startsWith("--port=")) {
                try {
                    httpPort = Integer.parseInt(a.substring("--port=".length()).trim());
                } catch (NumberFormatException e) {
                    System.err.println("Porta inválida: " + a);
                    System.exit(2);
                    return;
                }
            } else if (a.startsWith("--sql-port=")) {
                try {
                    sqlPort = Integer.parseInt(a.substring("--sql-port=".length()).trim());
                } catch (NumberFormatException e) {
                    System.err.println("Porta inválida: " + a);
                    System.exit(2);
                    return;
                }
            } else if (a.equals("--no-open")) {
                openBrowser = false;
            } else if (a.equals("--no-http")) {
                noHttp = true;
            } else if (a.equals("--no-sql")) {
                noSql = true;
            } else if (a.startsWith("--max-bytes=")) {
                try {
                    maxBytes = Long.parseLong(a.substring("--max-bytes=".length()).trim());
                    if (maxBytes < 1024 || maxBytes > HttpModels.MAX_ALLOWED_BYTES) {
                        System.err.println("--max-bytes fora do intervalo 1024–" + HttpModels.MAX_ALLOWED_BYTES + ".");
                        System.exit(2);
                        return;
                    }
                } catch (NumberFormatException e) {
                    System.err.println("--max-bytes inválido: " + a);
                    System.exit(2);
                    return;
                }
            } else if (a.equals("--no-keep-screen-on")) {
                keepScreenEnabled = false;
            } else if (a.equals("--no-teams-idle")) {
                teamsIdleEnabled = false;
            } else if (a.equals("--help") || a.equals("-h")) {
                printHelp();
                return;
            }
        }

        if (noHttp && noSql) {
            System.err.println("--no-http e --no-sql juntos não fazem sentido: nenhum cliente rodaria.");
            System.exit(2);
            return;
        }
        if (httpPort < 1 || httpPort > 65535 || sqlPort < 1 || sqlPort > 65535) {
            System.err.println("Porta fora do intervalo 1–65535.");
            System.exit(2);
            return;
        }
        if (httpPort == sqlPort) {
            System.err.println("As portas HTTP e SQL precisam ser diferentes.");
            System.exit(2);
            return;
        }

        System.out.println("══════════════════════════════════════════════");
        System.out.println("  Ponto local tools");
        System.out.println("══════════════════════════════════════════════");

        // Process-scope: assert "don't sleep" before any tool (and any network I/O) starts.
        AwakeGuard guard = new AwakeGuard(keepScreenEnabled, teamsIdleEnabled);
        guard.registerShutdownHook();
        guard.start();

        if (!noHttp) {
            try {
                HttpTool.start(httpPort, openBrowser, keepScreenEnabled, teamsIdleEnabled, maxBytes,
                        guard.keepScreenOn(), guard.idleMouse());
            } catch (Exception e) {
                System.err.println("HTTP tool não iniciou: " + e.getMessage());
                System.err.println("Tente outra porta: java -jar ponto-tools.jar --port=1985");
                guard.stop();
                System.exit(1);
                return;
            }
        }

        if (!noSql) {
            try {
                SqlTool.start(sqlPort, openBrowser);
            } catch (Exception e) {
                System.err.println("SQL tool não iniciou: " + e.getMessage());
                System.err.println("Tente outra porta: java -jar ponto-tools.jar --sql-port=1991");
                guard.stop();
                System.exit(1);
                return;
            }
        }

        if (!noHttp && !noSql) {
            System.out.println();
            System.out.println("HTTP client:  http://127.0.0.1:" + httpPort);
            System.out.println("SQL client:   http://127.0.0.1:" + sqlPort);
        }
        System.out.println("Ctrl+C para sair.");
    }

    private static void printHelp() {
        System.out.println("""
                ponto-tools — ferramentas locais do Ponto (Java 17+)

                usage
                  java -jar ponto-tools.jar
                  java -jar ponto-tools.jar --port=1984 --sql-port=1990
                  java -jar ponto-tools.jar --no-open
                  java -jar ponto-tools.jar --no-http
                  java -jar ponto-tools.jar --no-sql
                  java -jar ponto-tools.jar --max-bytes=8388608
                  java -jar ponto-tools.jar --no-keep-screen-on
                  java -jar ponto-tools.jar --no-teams-idle

                Um único JAR com dois clientes:
                  • Cliente HTTP  (estilo Postman/Bruno) — porta 1984
                  • Cliente SQL   (Oracle/PostgreSQL/MySQL/SQL Server) — porta 1990

                Ambos ficam só no loopback (127.0.0.1). As credenciais de banco e
                API ficam no keychain do sistema — nunca em arquivo.
                """);
    }

    private PontoTools() { }
}
