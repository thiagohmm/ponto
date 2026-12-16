package ponto.tools.bootstrap;

import ponto.tools.http.adapter.out.os.IdleMouse;
import ponto.tools.http.adapter.out.os.KeepScreenOn;

/**
 * Process-scope owner of the two "stay awake" helpers: keeps the display and
 * system awake ({@link KeepScreenOn}) and jiggles the mouse when idle so Teams
 * stays available ({@link IdleMouse}).
 *
 * <p>Both helpers are activated as soon as the JVM starts — before any tool
 * boots and before any network work — because their whole purpose is to
 * prevent the screen from sleeping while the process runs. Activation never
 * blocks the caller: it runs in a daemon thread, and a watchdog re-checks
 * every {@link #WATCHDOG_INTERVAL_MS} so a helper that died (or never
 * confirmed the handshake) is relaunched and the screen cannot start sleeping
 * again unnoticed.
 *
 * <p>The same instances are handed to the HTTP tool so
 * {@code GET/PUT /api/keep-screen-on} keeps working against them.
 */
public final class AwakeGuard {

    static final long WATCHDOG_INTERVAL_MS = 60_000;

    private final KeepScreenOn keepScreenOn;
    private final IdleMouse idleMouse;
    private final boolean keepScreenEnabled;
    private final boolean teamsIdleEnabled;
    private final long watchdogIntervalMs;
    private final Thread watchdog;

    private volatile boolean stopped;

    public AwakeGuard(boolean keepScreenEnabled, boolean teamsIdleEnabled) {
        this(new KeepScreenOn(), new IdleMouse(), keepScreenEnabled, teamsIdleEnabled);
    }

    public AwakeGuard(KeepScreenOn keepScreenOn, IdleMouse idleMouse,
                      boolean keepScreenEnabled, boolean teamsIdleEnabled) {
        this(keepScreenOn, idleMouse, keepScreenEnabled, teamsIdleEnabled, WATCHDOG_INTERVAL_MS);
    }

    AwakeGuard(KeepScreenOn keepScreenOn, IdleMouse idleMouse,
               boolean keepScreenEnabled, boolean teamsIdleEnabled, long watchdogIntervalMs) {
        this.keepScreenOn = keepScreenOn;
        this.idleMouse = idleMouse;
        this.keepScreenEnabled = keepScreenEnabled;
        this.teamsIdleEnabled = teamsIdleEnabled;
        this.watchdogIntervalMs = watchdogIntervalMs;
        this.watchdog = new Thread(this::watchdogLoop, "awake-guard-watchdog");
        this.watchdog.setDaemon(true);
    }

    public KeepScreenOn keepScreenOn() { return keepScreenOn; }
    public IdleMouse idleMouse() { return idleMouse; }
    public boolean keepScreenEnabled() { return keepScreenEnabled; }
    public boolean teamsIdleEnabled() { return teamsIdleEnabled; }

    /** Activates the helpers asynchronously and starts the re-assertion watchdog. */
    public void start() {
        if (keepScreenEnabled) {
            Thread t = new Thread(() -> activateKeepScreenOn("init"), "keep-screen-on-init");
            t.setDaemon(true);
            t.start();
        }
        if (teamsIdleEnabled) {
            Thread t = new Thread(() -> activateIdleMouse("init"), "teams-idle-init");
            t.setDaemon(true);
            t.start();
        }
        watchdog.start();
    }

    /** Registers the shutdown hook that restores normal sleep behavior on exit. */
    public void registerShutdownHook() {
        Runtime.getRuntime().addShutdownHook(new Thread(this::stop, "awake-guard-shutdown"));
    }

    /** Restores normal sleep behavior and stops the watchdog. */
    public void stop() {
        stopped = true;
        watchdog.interrupt();
        keepScreenOn.stop();
        idleMouse.stop();
        System.out.println("Execução restabelecida. A tela poderá desligar normalmente.");
    }

    private void activateKeepScreenOn(String phase) {
        if (stopped) return;
        if (!keepScreenOn.isSupported()) {
            System.err.println("Aviso: manter tela ligada indisponível neste sistema (sem PowerShell).");
            return;
        }
        if (keepScreenOn.start()) {
            System.out.println("Tela mantida ligada (" + phase + "). Use --no-keep-screen-on para desativar.");
        } else {
            String err = keepScreenOn.lastError();
            System.err.println("Aviso: não foi possível ativar o modo manter tela ligada"
                    + (err != null && !err.isBlank() ? " (" + err + ")" : "") + ".");
        }
    }

    private void activateIdleMouse(String phase) {
        if (stopped) return;
        if (!idleMouse.isSupported()) return;
        if (idleMouse.start()) {
            if ("init".equals(phase)) {
                System.out.println("Mouse idle: Teams mantido disponível a cada 2 min de inatividade.");
            }
        } else if ("init".equals(phase)) {
            String err = idleMouse.lastError();
            System.err.println("Aviso: não foi possível ativar o mouse idle"
                    + (err != null && !err.isBlank() ? " (" + err + ")" : "") + ".");
        }
    }

    private void watchdogLoop() {
        while (!stopped) {
            try {
                Thread.sleep(watchdogIntervalMs);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
            if (stopped) return;
            if (keepScreenEnabled && keepScreenOn.isSupported()
                    && !keepScreenOn.isStarting() && !keepScreenOn.isActive()) {
                activateKeepScreenOn("watchdog");
            }
            if (teamsIdleEnabled && idleMouse.isSupported()
                    && !idleMouse.isStarting() && !idleMouse.isActive()) {
                activateIdleMouse("watchdog");
            }
        }
    }

}