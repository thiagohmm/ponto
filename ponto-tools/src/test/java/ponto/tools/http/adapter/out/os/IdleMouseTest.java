package ponto.tools.http.adapter.out.os;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class IdleMouseTest {

    @Test
    void unsupportedEnvironmentDoesNothing() {
        IdleMouse i = new IdleMouse((String) null, cmd -> {
            fail("launcher should not be called when unsupported");
            return null;
        }, 2);
        assertFalse(i.isSupported());
        assertFalse(i.isActive());
        assertFalse(i.start());
        assertFalse(i.isActive());
        assertNull(i.lastError());
        i.stop();
    }

    @Test
    void resolvesPowerShellOnWindowsAndLinux() {
        assertEquals("powershell.exe", IdleMouse.resolvePowerShell("Windows 11", false));
        assertNull(IdleMouse.resolvePowerShell("Linux", false));
        assertNull(IdleMouse.resolvePowerShell("Mac OS X", false));
    }

    @Test
    void startIsIdempotentAndStopRestoresCleanly() {
        AtomicInteger starts = new AtomicInteger();
        FakeProcess proc = new FakeProcess("OK\n", true);
        IdleMouse i = new IdleMouse("powershell.exe", cmd -> {
            starts.incrementAndGet();
            assertEquals("powershell.exe", cmd.get(0));
            assertTrue(cmd.contains("-NoProfile"));
            assertTrue(cmd.contains("-WindowStyle"));
            assertTrue(cmd.contains("-EncodedCommand"));
            assertFalse(cmd.contains("-Command"));
            return proc;
        }, 2);

        assertTrue(i.isSupported());
        assertTrue(i.start());
        assertTrue(i.isActive());
        assertNull(i.lastError());
        assertEquals(1, starts.get());

        // Second start is a no-op while active
        assertTrue(i.start());
        assertEquals(1, starts.get());

        i.stop();
        assertFalse(i.isActive());
        assertTrue(proc.stdinClosed);
        assertFalse(proc.isAlive());
    }

    @Test
    void returnsFalseAndRecordsErrorWhenHelperFails() {
        FakeProcess proc = new FakeProcess("ERR\n", false);
        IdleMouse i = new IdleMouse("powershell.exe", cmd -> proc, 2);

        assertFalse(i.start());
        assertFalse(i.isActive());
        assertFalse(proc.isAlive());
        assertNotNull(i.lastError());
    }

    @Test
    void capturesDiagnosticOutputWhenHelperFailsUnexpectedly() {
        FakeProcess proc = new FakeProcess("Add-Type : compilation failed\n", false);
        IdleMouse i = new IdleMouse("powershell.exe", cmd -> proc, 2);

        assertFalse(i.start());
        assertFalse(i.isActive());
        assertNotNull(i.lastError());
        assertTrue(i.lastError().contains("compilation failed"));
    }

    @Test
    void returnsFalseAndRecordsErrorWhenLauncherThrows() {
        IdleMouse i = new IdleMouse("powershell.exe", cmd -> {
            throw new IOException("not found");
        }, 2);

        assertFalse(i.start());
        assertFalse(i.isActive());
        assertTrue(i.lastError().contains("not found"), i.lastError());
    }

    @Test
    void buildCommandUsesEncodedUtf16LeWithExpectedScript() {
        List<String> cmd = IdleMouse.buildCommand("powershell.exe");
        assertTrue(cmd.contains("-EncodedCommand"));
        assertFalse(cmd.contains("-Command"));
        String encoded = cmd.get(cmd.size() - 1);
        String script = new String(Base64.getDecoder().decode(encoded), StandardCharsets.UTF_16LE);

        assertTrue(script.contains("IDLE_THRESHOLD_MS = 120000"));
        assertTrue(script.contains("WIGGLE_MS = 3000"));
        assertTrue(script.contains("MOUSEEVENTF_MOVE | MOUSEEVENTF_ABSOLUTE"));
        assertTrue(script.contains("SendInput"));
        assertTrue(script.contains("GetLastInputInfo"));
        assertTrue(script.contains("kernel32.dll"));
        assertTrue(script.contains("SetCursorPos"));
        assertTrue(script.contains("Console.In.ReadLine"));
    }

    @Test
    void scriptIsCSharp5CompatibleAndReportsAddTypeErrors() {
        List<String> cmd = IdleMouse.buildCommand("powershell.exe");
        String script = new String(Base64.getDecoder().decode(cmd.get(cmd.size() - 1)), StandardCharsets.UTF_16LE);
        // Windows PowerShell 5.1 compiles with C# 5: a parameterless catch is a compile error.
        assertTrue(script.contains("catch (Exception) { }"), script);
        assertFalse(script.contains("catch { }"), script);
        assertTrue(script.contains("Add-Type -TypeDefinition"));
        assertTrue(script.contains("-ErrorAction Stop"));
        assertTrue(script.contains("ERR Add-Type: "));
    }

    @Test
    void resolvesPowerShellCandidatesWithPwshFallback() {
        assertEquals(List.of("powershell.exe", "pwsh.exe"), IdleMouse.resolvePowerShells("Windows 11", false));
        assertTrue(IdleMouse.resolvePowerShells("Linux", false).isEmpty());
        assertTrue(IdleMouse.resolvePowerShells("Mac OS X", false).isEmpty());
    }

    @Test
    void triesEveryCandidateAndKeepsTheLastError() {
        List<String> tried = new java.util.ArrayList<>();
        IdleMouse i = new IdleMouse(List.of("powershell.exe", "pwsh.exe"), cmd -> {
            tried.add(cmd.get(0));
            throw new java.io.IOException("absent");
        }, 1);

        assertFalse(i.start());
        assertEquals(List.of("powershell.exe", "pwsh.exe"), tried);
        assertNotNull(i.lastError());
        assertTrue(i.lastError().contains("powershell.exe: absent"), i.lastError());
        assertTrue(i.lastError().contains("pwsh.exe: absent"), i.lastError());
    }

    private static final class FakeProcess extends Process {
        private final InputStream stdout;
        private final OutputStream stdin;
        private final CountDownLatch exited = new CountDownLatch(1);
        private volatile boolean alive;
        volatile boolean stdinClosed;

        FakeProcess(String initialOutput, boolean stayAliveUntilStdinClose) {
            this.alive = stayAliveUntilStdinClose;
            if (!stayAliveUntilStdinClose) {
                this.exited.countDown();
            }
            this.stdout = new ByteArrayInputStream(initialOutput.getBytes(StandardCharsets.UTF_8));
            this.stdin = new OutputStream() {
                @Override
                public void write(int b) { }

                @Override
                public void close() {
                    stdinClosed = true;
                    alive = false;
                    exited.countDown();
                }
            };
        }

        @Override
        public OutputStream getOutputStream() {
            return stdin;
        }

        @Override
        public InputStream getInputStream() {
            return stdout;
        }

        @Override
        public InputStream getErrorStream() {
            return new ByteArrayInputStream(new byte[0]);
        }

        @Override
        public int waitFor() throws InterruptedException {
            exited.await();
            return 0;
        }

        @Override
        public boolean waitFor(long timeout, TimeUnit unit) throws InterruptedException {
            return exited.await(timeout, unit);
        }

        @Override
        public int exitValue() {
            if (alive) throw new IllegalThreadStateException();
            return 0;
        }

        @Override
        public void destroy() {
            alive = false;
            exited.countDown();
        }

        @Override
        public Process destroyForcibly() {
            destroy();
            return this;
        }

        @Override
        public boolean isAlive() {
            return alive;
        }
    }
}
