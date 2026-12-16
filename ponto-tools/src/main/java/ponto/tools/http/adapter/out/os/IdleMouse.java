package ponto.tools.http.adapter.out.os;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Keeps Microsoft Teams available when the user has stopped using the mouse:
 * a hidden PowerShell helper monitors {@code GetLastInputInfo} and, once the
 * system has been idle for 2 minutes, simulates mouse movement for 3 seconds
 * (no clicks — only {@code SendInput} MOUSEEVENTF_MOVE) so the session stays
 * active. The cursor is restored to its original position afterwards. While
 * the user stays idle, the jiggler repeats every ~2 minutes.
 *
 * <p>Works on both native Windows and WSL2 by spawning a hidden PowerShell
 * helper via {@code -EncodedCommand}; Windows PowerShell 5.1 is tried first and
 * {@code pwsh.exe} (PowerShell 7+) as fallback. Closing stdin
 * (normal stop, Ctrl+C shutdown hook, or abrupt JVM exit) unblocks the helper
 * immediately so it restores the cursor and exits cleanly.
 */
public final class IdleMouse {

    /**
     * C# 5-compatible snippet (works on Windows PowerShell 5.1 / .NET Framework 4.x
     * as well as PowerShell 7+). Passed via {@code -EncodedCommand} (UTF-16LE Base64)
     * so quotes inside {@code [DllImport("user32.dll")]} are never stripped.
     */
    static final String POWERSHELL_SCRIPT =
            "try {\n"
            + "  Add-Type -TypeDefinition '\n"
            + "using System;\n"
            + "using System.Runtime.InteropServices;\n"
            + "using System.Threading;\n"
            + "public static class IdleMouseNative {\n"
            + "    private const int IDLE_THRESHOLD_MS = 120000;\n"
            + "    private const int WIGGLE_MS = 3000;\n"
            + "    private const int POLL_MS = 5000;\n"
            + "    private const int MOVE_MS = 200;\n"
            + "    private const int MAX_DELTA_PX = 8;\n"
            + "    private const uint MOUSEEVENTF_MOVE = 0x0001;\n"
            + "    private const uint MOUSEEVENTF_ABSOLUTE = 0x8000;\n"
            + "    [StructLayout(LayoutKind.Sequential)]\n"
            + "    private struct LASTINPUTINFO { public int cbSize; public uint dwTime; }\n"
            + "    [DllImport(\"user32.dll\")] private static extern bool GetLastInputInfo(ref LASTINPUTINFO plii);\n"
            + "    [DllImport(\"kernel32.dll\")] private static extern uint GetTickCount();\n"
            + "    [StructLayout(LayoutKind.Sequential)]\n"
            + "    private struct POINT { public int x; public int y; }\n"
            + "    [DllImport(\"user32.dll\")] private static extern bool GetCursorPos(out POINT lpPoint);\n"
            + "    [DllImport(\"user32.dll\")] private static extern bool SetCursorPos(int x, int y);\n"
            + "    [DllImport(\"user32.dll\")] private static extern int GetSystemMetrics(int nIndex);\n"
            + "    private const int SM_CXSCREEN = 0x0030;\n"
            + "    private const int SM_CYSCREEN = 0x0031;\n"
            + "    [StructLayout(LayoutKind.Sequential)]\n"
            + "    private struct MOUSEINPUT { public int dx; public int dy; public uint mouseData; public uint dwFlags; public uint time; public IntPtr dwExtraInfo; }\n"
            + "    [StructLayout(LayoutKind.Sequential)]\n"
            + "    private struct INPUT { public uint type; public MOUSEINPUT mi; }\n"
            + "    private const uint INPUT_MOUSE = 0x00000000;\n"
            + "    [DllImport(\"user32.dll\", SetLastError = true)] private static extern uint SendInput(uint nInputs, INPUT[] pInputs, int cbSize);\n"
            + "    private static void MoveTo(int x, int y, int screenW, int screenH) {\n"
            + "        long nx = (long)x * 65535L / screenW;\n"
            + "        long ny = (long)y * 65535L / screenH;\n"
            + "        if (nx < 0) nx = 0; if (nx > 65535) nx = 65535;\n"
            + "        if (ny < 0) ny = 0; if (ny > 65535) ny = 65535;\n"
            + "        var input = new INPUT { type = INPUT_MOUSE, mi = new MOUSEINPUT { dx = (int)nx, dy = (int)ny, dwFlags = MOUSEEVENTF_MOVE | MOUSEEVENTF_ABSOLUTE } };\n"
            + "        SendInput(1, new INPUT[] { input }, Marshal.SizeOf(typeof(INPUT)));\n"
            + "    }\n"
            + "    private static int IdleMs() {\n"
            + "        var info = new LASTINPUTINFO(); info.cbSize = Marshal.SizeOf(typeof(LASTINPUTINFO));\n"
            + "        if (!GetLastInputInfo(ref info)) return 0;\n"
            + "        uint elapsed = GetTickCount() - info.dwTime;\n"
            + "        return (int)elapsed;\n"
            + "    }\n"
            + "    private static void Wiggle() {\n"
            + "        var pt = new POINT();\n"
            + "        if (!GetCursorPos(out pt)) return;\n"
            + "        int screenW = GetSystemMetrics(SM_CXSCREEN);\n"
            + "        int screenH = GetSystemMetrics(SM_CYSCREEN);\n"
            + "        var rng = new Random();\n"
            + "        long start = GetTickCount();\n"
            + "        while ((long)(GetTickCount() - start) < WIGGLE_MS) {\n"
            + "            int dx = rng.Next(-MAX_DELTA_PX, MAX_DELTA_PX + 1);\n"
            + "            int dy = rng.Next(-MAX_DELTA_PX, MAX_DELTA_PX + 1);\n"
            + "            MoveTo(pt.x + dx, pt.y + dy, screenW, screenH);\n"
            + "            Thread.Sleep(MOVE_MS);\n"
            + "        }\n"
            + "        SetCursorPos(pt.x, pt.y);\n"
            + "    }\n"
            + "    public static int Run() {\n"
            + "        Console.WriteLine(\"OK\");\n"
            + "        Console.Out.Flush();\n"
            + "        using (var stop = new ManualResetEventSlim(false)) {\n"
            + "            var reader = new Thread(() => {\n"
            + "                try { Console.In.ReadLine(); } catch (Exception) { }\n"
            + "                stop.Set();\n"
            + "            });\n"
            + "            reader.IsBackground = true;\n"
            + "            reader.Start();\n"
            + "            while (!stop.Wait(POLL_MS)) {\n"
            + "                if (IdleMs() >= IDLE_THRESHOLD_MS) {\n"
            + "                    Wiggle();\n"
            + "                }\n"
            + "            }\n"
            + "        }\n"
            + "        return 0;\n"
            + "    }\n"
            + "}\n"
            + "' -ErrorAction Stop\n"
            + "} catch {\n"
            + "  Write-Output ('ERR Add-Type: ' + $_.Exception.Message)\n"
            + "  exit 1\n"
            + "}\n"
            + "exit [IdleMouseNative]::Run()\n";

    private static final long START_TIMEOUT_SECONDS = 30;
    private static final long STOP_TIMEOUT_SECONDS = 2;
    private static final int MAX_ERROR_LENGTH = 400;

    @FunctionalInterface
    public interface ProcessLauncher {
        Process start(List<String> command) throws IOException;
    }

    private record ReadyResult(boolean ok, String error) { }

    private final Object lock = new Object();
    private final List<String> candidates;
    private final String powershellPath;
    private final ProcessLauncher launcher;
    private final long startTimeoutSeconds;

    private Process process;
    private boolean active;
    private boolean starting;
    private String lastError;

    public IdleMouse() {
        this(resolvePowerShells(System.getProperty("os.name", ""), Wsl.isWsl()),
                cmd -> new ProcessBuilder(cmd).redirectErrorStream(true).start(),
                START_TIMEOUT_SECONDS);
    }

    /** Single-candidate constructor (tests and explicit configuration). */
    public IdleMouse(String powershellPath, ProcessLauncher launcher, long startTimeoutSeconds) {
        this(powershellPath == null || powershellPath.isBlank()
                        ? List.of() : List.of(powershellPath.trim()),
                launcher, startTimeoutSeconds);
    }

    public IdleMouse(List<String> candidates, ProcessLauncher launcher, long startTimeoutSeconds) {
        this.candidates = List.copyOf(candidates);
        this.powershellPath = this.candidates.isEmpty() ? null : this.candidates.get(0);
        this.launcher = launcher;
        this.startTimeoutSeconds = startTimeoutSeconds;
    }

    static String resolvePowerShell(String osName, boolean isWsl) {
        String os = osName == null ? "" : osName.toLowerCase(Locale.ROOT);
        if (os.contains("win")) {
            return "powershell.exe";
        }
        if (isWsl) {
            Path ps = Path.of("/mnt/c/Windows/System32/WindowsPowerShell/v1.0/powershell.exe");
            if (Files.isRegularFile(ps)) return ps.toString();
            Path psLower = Path.of("/mnt/c/windows/system32/windowspowershell/v1.0/powershell.exe");
            if (Files.isRegularFile(psLower)) return psLower.toString();
        }
        return null;
    }

    /**
     * PowerShell executables to try, in order: Windows PowerShell 5.1 first
     * (present on every Windows install), then PowerShell 7+ ({@code pwsh.exe}).
     */
    static List<String> resolvePowerShells(String osName, boolean isWsl) {
        if (osName != null && osName.toLowerCase(Locale.ROOT).contains("win")) {
            return List.of("powershell.exe", "pwsh.exe");
        }
        String wsl = resolvePowerShell(osName, isWsl);
        return wsl == null ? List.of() : List.of(wsl);
    }

    static String encodePowerShell(String script) {
        return Base64.getEncoder().encodeToString(script.getBytes(StandardCharsets.UTF_16LE));
    }

    public boolean isSupported() {
        return powershellPath != null && !powershellPath.isBlank();
    }

    public boolean isActive() {
        synchronized (lock) {
            return active && process != null && process.isAlive();
        }
    }

    public boolean isStarting() {
        synchronized (lock) {
            return starting;
        }
    }

    public String lastError() {
        synchronized (lock) {
            return lastError;
        }
    }

    /**
     * Activates the idle mouse jiggler (idempotent). Returns {@code true} if active.
     */
    public boolean start() {
        synchronized (lock) {
            if (!isSupported()) return false;
            if (active && process != null && process.isAlive()) return true;
            if (process != null) {
                terminate(process);
                process = null;
                active = false;
            }
            this.lastError = null;
            this.starting = true;
        }

        StringBuilder errors = new StringBuilder();
        for (String ps : candidates) {
            Process p;
            synchronized (lock) {
                if (!starting) return false;
                try {
                    p = launcher.start(buildCommand(ps));
                } catch (IOException e) {
                    append(errors, ps, e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
                    continue;
                }
                this.process = p;
            }

            ReadyResult res = waitForReady(p, startTimeoutSeconds);

            synchronized (lock) {
                if (!starting) {
                    // stop() was called concurrently while starting
                    terminate(p);
                    if (this.process == p) this.process = null;
                    return false;
                }
                this.starting = false;
                if (res.ok && p.isAlive()) {
                    this.active = true;
                    this.lastError = null;
                    return true;
                }
                terminate(p);
                if (this.process == p) this.process = null;
                this.active = false;
                append(errors, ps, res.error != null ? res.error : "processo auxiliar encerrou inesperadamente");
            }
        }

        synchronized (lock) {
            this.starting = false;
            this.lastError = errors.length() == 0
                    ? "nenhum helper PowerShell pôde ser iniciado"
                    : truncate(errors.toString());
        }
        return false;
    }

    private static void append(StringBuilder out, String ps, String error) {
        if (out.length() > 0) out.append(" | ");
        out.append(ps).append(": ").append(error);
    }

    /**
     * Stops the jiggler (restores the cursor and terminates the helper process).
     */
    public void stop() {
        Process p;
        synchronized (lock) {
            p = this.process;
            this.process = null;
            this.active = false;
            this.starting = false;
            this.lastError = null;
        }
        if (p != null) {
            terminate(p);
        }
    }

    static List<String> buildCommand(String powershellPath) {
        return List.of(
                powershellPath,
                "-NoProfile",
                "-NonInteractive",
                "-WindowStyle", "Hidden",
                "-EncodedCommand", encodePowerShell(POWERSHELL_SCRIPT)
        );
    }

    private static ReadyResult waitForReady(Process p, long timeoutSeconds) {
        CompletableFuture<ReadyResult> ready = CompletableFuture.supplyAsync(() -> {
            StringBuilder diag = new StringBuilder();
            try {
                BufferedReader reader = new BufferedReader(
                        new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8));
                String line;
                while ((line = reader.readLine()) != null) {
                    String trimmed = line.trim();
                    if ("OK".equals(trimmed)) return new ReadyResult(true, null);
                    if (trimmed.startsWith("ERR")) {
                        String detail = trimmed.substring(3).trim();
                        return new ReadyResult(false, detail.isEmpty()
                                ? "helper idle-mouse retornou erro" : detail);
                    }
                    if (!trimmed.isEmpty() && diag.length() < MAX_ERROR_LENGTH) {
                        if (diag.length() > 0) diag.append(" | ");
                        diag.append(trimmed);
                    }
                }
                String msg = diag.isEmpty()
                        ? "helper PowerShell encerrou sem confirmar ativação"
                        : truncate(diag.toString());
                return new ReadyResult(false, msg);
            } catch (IOException e) {
                return new ReadyResult(false, e.getMessage() == null ? "erro de leitura" : e.getMessage());
            }
        });
        try {
            return ready.get(timeoutSeconds, TimeUnit.SECONDS);
        } catch (TimeoutException e) {
            ready.cancel(true);
            return new ReadyResult(false, "timeout após " + timeoutSeconds + "s aguardando PowerShell");
        } catch (Exception e) {
            ready.cancel(true);
            return new ReadyResult(false, e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
        }
    }

    private static String truncate(String s) {
        return s.length() <= MAX_ERROR_LENGTH ? s : s.substring(0, MAX_ERROR_LENGTH) + "...";
    }

    private static void terminate(Process p) {
        try {
            p.getOutputStream().close();
        } catch (IOException ignored) {
            // best-effort signal via EOF
        }
        try {
            if (!p.waitFor(STOP_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                p.destroyForcibly();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            p.destroyForcibly();
        }
    }
}
