package ponto.tools.bootstrap;

import org.junit.jupiter.api.Test;
import ponto.tools.http.adapter.out.os.IdleMouse;
import ponto.tools.http.adapter.out.os.KeepScreenOn;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Os helpers de "não dormir" pertencem ao processo: ligados já no boot,
 * desligados no stop() e religados pelo watchdog se morrerem.
 */
class AwakeGuardTest {

    private static IdleMouse idleMouse() {
        return new IdleMouse(List.of("powershell.exe"), cmd -> new FakeProcess(), 1);
    }

    @Test
    void startActivatesHelpersAndStopRestoresSleep() throws Exception {
        FakeProcess k = new FakeProcess();
        FakeProcess m = new FakeProcess();
        AwakeGuard guard = new AwakeGuard(
                new KeepScreenOn(List.of("powershell.exe"), cmd -> k, 1),
                new IdleMouse(List.of("powershell.exe"), cmd -> m, 1),
                true, true, 50);

        guard.start();
        // Os fakes nascem vivos, então k.alive/m.alive não provam que o helper
        // subiu: o sinal real de pronto é o handshake concluído (isActive). Sem
        // isso o stop() corre antes do spawn e não há processo a matar (flaky).
        awaitTrue(() -> guard.keepScreenOn().isActive() && guard.idleMouse().isActive());
        assertTrue(k.alive, "keep-screen-on deveria estar ativo");
        assertTrue(m.alive, "idle-mouse deveria estar ativo");

        guard.stop();
        assertFalse(k.alive);
        assertFalse(m.alive);
        assertFalse(k.alive, "helper keep-screen-on deve ser morto no stop()");
    }

    @Test
    void disabledFlagsDoNotActivateHelpers() {
        AtomicInteger launches = new AtomicInteger();
        AwakeGuard guard = new AwakeGuard(
                new KeepScreenOn(List.of("powershell.exe"), cmd -> { launches.incrementAndGet(); return new FakeProcess(); }, 1),
                new IdleMouse(List.of("powershell.exe"), cmd -> { launches.incrementAndGet(); return new FakeProcess(); }, 1),
                false, false, 50);

        guard.start();
        sleep(300);
        assertEquals(0, launches.get(), "--no-keep-screen-on/--no-teams-idle não devem ligar helper nenhum");
        guard.stop();
    }

    @Test
    void watchdogRelaunchesDiedHelper() throws Exception {
        AtomicInteger starts = new AtomicInteger();
        FakeProcess[] holder = new FakeProcess[1];
        AwakeGuard guard = new AwakeGuard(
                new KeepScreenOn(List.of("powershell.exe"), cmd -> {
                    holder[0] = new FakeProcess();
                    starts.incrementAndGet();
                    return holder[0];
                }, 1),
                idleMouse(), true, false, 100);
        guard.start();
        awaitTrue(() -> starts.get() >= 1 && holder[0].alive);
        assertEquals(1, starts.get());

        // Helper dies (crash, killed by the OS...): the guard must bring it back.
        holder[0].alive = false;
        awaitTrue(() -> starts.get() >= 2);
        assertTrue(starts.get() >= 2, "watchdog deveria religar o helper morto");
        guard.stop();
    }

    private static void awaitTrue(java.util.function.BooleanSupplier cond) throws Exception {
        long deadline = System.currentTimeMillis() + 5000;
        while (!cond.getAsBoolean() && System.currentTimeMillis() < deadline) {
            sleep(25);
        }
        assertTrue(cond.getAsBoolean(), "condição não se cumpriu em 5s");
    }

    private static void sleep(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }

    /** Minimal helper process: answers OK, dies when its stdin is closed (like the real one). */
    private static final class FakeProcess extends Process {
        private volatile boolean alive = true;
        private final OutputStream stdin = new OutputStream() {
            private final ByteArrayOutputStream buf = new ByteArrayOutputStream();

            @Override public void write(int b) { buf.write(b); }
            @Override public void close() { alive = false; }
        };

        @Override public OutputStream getOutputStream() { return stdin; }
        @Override public InputStream getInputStream() {
            return new ByteArrayInputStream("OK\n".getBytes(StandardCharsets.UTF_8));
        }
        @Override public InputStream getErrorStream() {
            return new ByteArrayInputStream(new byte[0]);
        }
        @Override public int waitFor() { return 0; }
        @Override public boolean waitFor(long timeout, TimeUnit unit) { return true; }
        @Override public int exitValue() { return 0; }
        @Override public void destroy() { alive = false; }
        @Override public Process destroyForcibly() { alive = false; return this; }
        @Override public boolean isAlive() { return alive; }
    }
}