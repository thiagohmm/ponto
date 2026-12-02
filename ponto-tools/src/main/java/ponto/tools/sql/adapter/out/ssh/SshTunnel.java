package ponto.tools.sql.adapter.out.ssh;

import com.jcraft.jsch.JSch;
import com.jcraft.jsch.Session;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Properties;

/**
 * Local SSH port-forwarding tunnel (127.0.0.1:localPort -> targetHost:targetPort).
 * Cross-platform via JSch (supports ed25519, rsa-sha2-256/512 and OpenSSH keys).
 */
public final class SshTunnel implements AutoCloseable {

    private final Session session;
    private final int localPort;

    private SshTunnel(Session session, int localPort) {
        this.session = session;
        this.localPort = localPort;
    }

    public int localPort() { return localPort; }

    public static SshTunnel open(Map<String, Object> c,
                                 String targetHost, int targetPort,
                                 String sshPassword, String sshPrivateKeyPem, String sshPassphrase) throws Exception {
        String sshHost = str(c.get("sshHost"));
        int sshPort = intVal(c.get("sshPort"), 22);
        String sshUser = str(c.get("sshUser"));
        if (sshHost.isEmpty()) throw new IllegalArgumentException("SSH Tunnel: host SSH obrigatório.");
        if (sshPort < 1 || sshPort > 65535) throw new IllegalArgumentException("SSH Tunnel: porta SSH inválida.");
        if (sshUser.isEmpty()) throw new IllegalArgumentException("SSH Tunnel: usuário SSH obrigatório.");
        if (targetHost == null || targetHost.isBlank() || targetPort < 1) {
            throw new IllegalArgumentException("SSH Tunnel: host/porta de destino do banco obrigatórios.");
        }

        String authType = str(c.get("sshAuthType")).toUpperCase();
        if (authType.isEmpty()) authType = "PASSWORD";
        int requestedLocalPort = intVal(c.get("sshLocalPort"), 0);
        int aliveMs = intVal(c.get("sshAliveIntervalMs"), 30_000);
        int timeoutMs = intVal(c.get("sshConnectTimeoutMs"), 15_000);

        JSch jsch = new JSch();
        String keyPath = expandHome(str(c.get("sshPrivateKeyPath")));
        byte[] passBytes = (sshPassphrase == null || sshPassphrase.isEmpty())
                ? null : sshPassphrase.getBytes(StandardCharsets.UTF_8);

        if ("PUBLIC_KEY".equals(authType)) {
            if (sshPrivateKeyPem != null && !sshPrivateKeyPem.isBlank()) {
                jsch.addIdentity("ponto-inline-key",
                        sshPrivateKeyPem.getBytes(StandardCharsets.UTF_8), null, passBytes);
            } else if (!keyPath.isEmpty()) {
                if (!Files.isRegularFile(Path.of(keyPath))) {
                    throw new IllegalArgumentException("SSH Tunnel: chave privada não encontrada em " + keyPath);
                }
                if (passBytes != null) jsch.addIdentity(keyPath, sshPassphrase);
                else jsch.addIdentity(keyPath);
            } else {
                throw new IllegalArgumentException("SSH Tunnel: informe o arquivo ou conteúdo PEM da chave privada.");
            }
        } else if ("AGENT".equals(authType)) {
            // Try standard OpenSSH user keys when agent mode is selected locally
            String home = System.getProperty("user.home", "");
            for (String candidate : new String[] {"id_ed25519", "id_ecdsa", "id_rsa"}) {
                Path p = Path.of(home, ".ssh", candidate);
                if (Files.isRegularFile(p)) {
                    try {
                        if (passBytes != null) jsch.addIdentity(p.toString(), sshPassphrase);
                        else jsch.addIdentity(p.toString());
                    } catch (Exception ignored) { }
                }
            }
        }

        Session session = jsch.getSession(sshUser, sshHost, sshPort);
        if ("PASSWORD".equals(authType) && sshPassword != null) {
            session.setPassword(sshPassword);
        }
        Properties cfg = new Properties();
        cfg.put("StrictHostKeyChecking", "no");
        if ("PUBLIC_KEY".equals(authType) || "AGENT".equals(authType)) {
            cfg.put("PreferredAuthentications", "publickey,keyboard-interactive,password");
        } else {
            cfg.put("PreferredAuthentications", "password,keyboard-interactive,publickey");
        }
        session.setConfig(cfg);
        if (aliveMs > 0) session.setServerAliveInterval(aliveMs);
        session.connect(Math.max(1000, timeoutMs));
        try {
            int bound = session.setPortForwardingL("127.0.0.1", Math.max(0, requestedLocalPort), targetHost, targetPort);
            return new SshTunnel(session, bound);
        } catch (Exception e) {
            session.disconnect();
            throw e;
        }
    }

    private static String expandHome(String path) {
        if (path.startsWith("~/") || path.startsWith("~\\")) {
            return System.getProperty("user.home", "") + path.substring(1);
        }
        return path;
    }

    private static String str(Object o) { return o == null ? "" : String.valueOf(o).trim(); }

    private static int intVal(Object o, int def) {
        if (o instanceof Number n) return n.intValue();
        if (o == null) return def;
        try {
            String s = String.valueOf(o).trim();
            return s.isEmpty() ? def : Integer.parseInt(s);
        } catch (NumberFormatException e) { return def; }
    }

    @Override
    public void close() {
        try {
            if (session != null && session.isConnected()) session.disconnect();
        } catch (Exception ignored) { }
    }
}
