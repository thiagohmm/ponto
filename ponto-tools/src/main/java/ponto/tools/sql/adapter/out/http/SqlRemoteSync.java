package ponto.tools.sql.adapter.out.http;

import ponto.tools.sql.adapter.out.storage.SqlStore;
import ponto.tools.sql.application.port.out.SqlRemoteSyncPort;
import ponto.tools.shared.adapter.in.web.JsonMap;

import java.net.CookieManager;
import java.net.CookiePolicy;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Syncs the local SQL connections with the Ponto server DB
 * ({@code GET/PUT /api/sql-client/connections}).
 */
public final class SqlRemoteSync implements SqlRemoteSyncPort {

    public static final String DEFAULT_URL = "https://ponto-thiagohmm1.us1.pitunnel.net";

    private final Path configFile;
    private final tools.jackson.databind.json.JsonMapper json = new tools.jackson.databind.json.JsonMapper();
    private final CookieManager cookies = new CookieManager(null, CookiePolicy.ACCEPT_ALL);
    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .cookieHandler(cookies)
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();

    public SqlRemoteSync(Path dataDir) {
        this.configFile = dataDir.resolve("remote.json");
    }

    public Path configPath() { return configFile; }

    @SuppressWarnings("unchecked")
    public Map<String, Object> loadConfigInternal() {
        try {
            if (!Files.isRegularFile(configFile)) {
                return envConfig();
            }
            Map<String, Object> m = json.readValue(Files.readString(configFile), Map.class);
            String url = str(m.get("url"), DEFAULT_URL);
            String user = str(m.get("user"), env("PONTO_WEB_USER", ""));
            String password = str(m.get("password"), env("PONTO_WEB_PASSWORD", ""));
            int companyId = (int) num(m.get("companyId"), 1);
            boolean enabled = m.get("enabled") == null || Boolean.TRUE.equals(m.get("enabled"))
                    || "true".equalsIgnoreCase(String.valueOf(m.get("enabled")));
            // env overrides when set
            if (!env("PONTO_URL", "").isBlank()) url = env("PONTO_URL", url);
            if (!env("PONTO_WEB_USER", "").isBlank()) user = env("PONTO_WEB_USER", user);
            if (!env("PONTO_WEB_PASSWORD", "").isBlank()) password = env("PONTO_WEB_PASSWORD", password);
            String cid = env("PONTO_COMPANY_ID", "");
            if (!cid.isBlank()) {
                try { companyId = Integer.parseInt(cid.trim()); } catch (NumberFormatException ignored) { }
            }
            return normalize(new LinkedHashMap<>(Map.of(
                    "url", url, "user", user, "password", password,
                    "companyId", companyId, "enabled", enabled)));
        } catch (Exception e) {
            return envConfig();
        }
    }

    public Map<String, Object> saveConfigInternal(Map<String, Object> cfg) throws Exception {
        Map<String, Object> n = normalize(cfg);
        Files.createDirectories(configFile.getParent());
        Files.writeString(configFile, json.writerWithDefaultPrettyPrinter().writeValueAsString(n));
        // The file holds the server password — owner-only on POSIX.
        try {
            Files.setPosixFilePermissions(configFile,
                    java.util.Set.of(java.nio.file.attribute.PosixFilePermission.OWNER_READ,
                            java.nio.file.attribute.PosixFilePermission.OWNER_WRITE));
            Files.setPosixFilePermissions(configFile.getParent(),
                    java.util.Set.of(java.nio.file.attribute.PosixFilePermission.OWNER_READ,
                            java.nio.file.attribute.PosixFilePermission.OWNER_WRITE,
                            java.nio.file.attribute.PosixFilePermission.OWNER_EXECUTE));
        } catch (UnsupportedOperationException | java.io.IOException ignored) {
            // Non-POSIX filesystem: the OS decides.
        }
        return n;
    }

    public boolean configuredInternal(Map<String, Object> cfg) {
        return cfg != null
                && Boolean.TRUE.equals(cfg.get("enabled"))
                && !String.valueOf(cfg.getOrDefault("user", "")).isBlank()
                && !String.valueOf(cfg.getOrDefault("password", "")).isBlank();
    }

    /**
     * Pull connections from the server and decrypt the secrets using the Ponto password.
     */
    public Map<String, Object> pullInternal(Map<String, Object> cfg) throws Exception {
        Map<String, Object> n = normalize(cfg);
        String url = String.valueOf(n.get("url"));
        int companyId = (int) num(n.get("companyId"), 1);
        String password = String.valueOf(n.get("password"));
        login(n);
        HttpRequest req = HttpRequest.newBuilder(URI.create(url + "/api/sql-client/connections?companyId=" + companyId))
                .timeout(Duration.ofSeconds(30))
                .header("Accept", "application/json")
                .GET()
                .build();
        HttpResponse<String> res = http.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (res.statusCode() == 401) {
            login(n);
            res = http.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        }
        if (res.statusCode() >= 400) {
            throw new IllegalStateException("pull HTTP " + res.statusCode() + ": " + truncate(res.body()));
        }
        @SuppressWarnings("unchecked")
        Map<String, Object> data = json.readValue(res.body(), Map.class);
        if (data == null) return Map.of();
        // Decrypt secrets in the connections
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> conns = (List<Map<String, Object>>) data.get("connections");
        if (conns != null && !conns.isEmpty()) {
            javax.crypto.SecretKey key = SecretCrypto.deriveKey(password);
            List<Map<String, Object>> decrypted = new ArrayList<>();
            for (Map<String, Object> c : conns) {
                if (c == null) continue;
                Map<String, Object> out = new LinkedHashMap<>(c);
                // Decrypt encrypted secret fields
                for (String field : List.of("passwordEnc", "sslKeyPasswordEnc", "sslTrustPasswordEnc", "sshPasswordEnc", "sshPrivateKeyEnc", "sshPassphraseEnc")) {
                    Object enc = out.get(field);
                    if (enc != null && !String.valueOf(enc).isEmpty()) {
                        String plain = SecretCrypto.decrypt(String.valueOf(enc), key);
                        // Map encrypted field names back to plain field names
                        switch (field) {
                            case "passwordEnc": out.put("password", plain); break;
                            case "sslKeyPasswordEnc": out.put("sslKeyPassword", plain); break;
                            case "sslTrustPasswordEnc": out.put("sslTrustPassword", plain); break;
                            case "sshPasswordEnc": out.put("sshPassword", plain); break;
                            case "sshPrivateKeyEnc": out.put("sshPrivateKey", plain); break;
                            case "sshPassphraseEnc": out.put("sshPassphrase", plain); break;
                        }
                        out.remove(field);
                    }
                }
                decrypted.add(out);
            }
            data.put("connections", decrypted);
        }
        return data;
    }

    /**
     * Push connections to the server with encrypted secrets.
     */
    public Map<String, Object> pushInternal(Map<String, Object> cfg, Map<String, Object> connections) throws Exception {
        Map<String, Object> n = normalize(cfg);
        String url = String.valueOf(n.get("url"));
        int companyId = (int) num(n.get("companyId"), 1);
        String password = String.valueOf(n.get("password"));
        login(n);
        Map<String, Object> body = new LinkedHashMap<>(connections);
        body.remove("revision");
        body.remove("upd");
        // Encrypt secrets in each connection
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> conns = (List<Map<String, Object>>) body.get("connections");
        if (conns != null && !conns.isEmpty()) {
            javax.crypto.SecretKey key = SecretCrypto.deriveKey(password);
            List<Map<String, Object>> encrypted = new ArrayList<>();
            for (Map<String, Object> c : conns) {
                if (c == null) continue;
                Map<String, Object> out = new LinkedHashMap<>(c);
                // Encrypt each secret field
                for (String field : List.of("password", "sslKeyPassword", "sslTrustPassword", "sshPassword", "sshPrivateKey", "sshPassphrase")) {
                    Object val = out.get(field);
                    if (val != null && !String.valueOf(val).isEmpty()) {
                        String enc = SecretCrypto.encrypt(String.valueOf(val), key);
                        out.put(field + "Enc", enc);
                        out.remove(field);
                    }
                }
                encrypted.add(out);
            }
            body.put("connections", encrypted);
        }
        String payload = json.writeValueAsString(body);
        HttpRequest req = HttpRequest.newBuilder(URI.create(url + "/api/sql-client/connections?companyId=" + companyId))
                .timeout(Duration.ofSeconds(30))
                .header("Content-Type", "application/json")
                .header("Accept", "application/json")
                .PUT(HttpRequest.BodyPublishers.ofString(payload))
                .build();
        HttpResponse<String> res = http.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (res.statusCode() == 401) {
            login(n);
            res = http.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        }
        if (res.statusCode() >= 400) {
            throw new IllegalStateException("push HTTP " + res.statusCode() + ": " + truncate(res.body()));
        }
        @SuppressWarnings("unchecked")
        Map<String, Object> data = json.readValue(res.body(), Map.class);
        return data == null ? Map.of() : data;
    }

    private void login(Map<String, Object> cfg) throws Exception {
        String url = String.valueOf(cfg.get("url"));
        String user = String.valueOf(cfg.get("user"));
        String password = String.valueOf(cfg.get("password"));
        Map<String, String> body = Map.of("user", user, "password", password);
        HttpRequest req = HttpRequest.newBuilder(URI.create(url + "/api/login"))
                .timeout(Duration.ofSeconds(20))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)))
                .build();
        HttpResponse<String> res = http.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (res.statusCode() >= 400) {
            throw new IllegalStateException("login HTTP " + res.statusCode() + ": " + truncate(res.body()));
        }
    }

    private Map<String, Object> envConfig() {
        String url = env("PONTO_URL", DEFAULT_URL);
        String user = env("PONTO_WEB_USER", "");
        String pass = env("PONTO_WEB_PASSWORD", "");
        int companyId = 1;
        try {
            String cid = env("PONTO_COMPANY_ID", "1");
            companyId = Integer.parseInt(cid.trim());
        } catch (NumberFormatException ignored) { }
        boolean enabled = !user.isBlank() && !pass.isBlank();
        return normalize(new LinkedHashMap<>(Map.of(
                "url", url, "user", user, "password", pass,
                "companyId", companyId, "enabled", enabled)));
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> normalize(Map<String, Object> cfg) {
        Map<String, Object> out = new LinkedHashMap<>(cfg);
        String u = String.valueOf(out.getOrDefault("url", DEFAULT_URL));
        if (u == null || u.isBlank()) u = DEFAULT_URL;
        while (u.endsWith("/")) u = u.substring(0, u.length() - 1);
        out.put("url", u);
        out.put("user", String.valueOf(out.getOrDefault("user", "")).trim());
        out.put("password", String.valueOf(out.getOrDefault("password", "")));
        int cid = (int) num(out.get("companyId"), 1);
        if (cid <= 0) cid = 1;
        out.put("companyId", cid);
        out.put("enabled", out.get("enabled") == null || Boolean.TRUE.equals(out.get("enabled"))
                || "true".equalsIgnoreCase(String.valueOf(out.get("enabled"))));
        return out;
    }

    private static String env(String k, String d) {
        String v = System.getenv(k);
        return v == null || v.isBlank() ? d : v.trim();
    }

    private static String str(Object o, String d) {
        return o == null ? d : String.valueOf(o);
    }

    private static long num(Object o, long d) {
        if (o instanceof Number n) return n.longValue();
        if (o == null) return d;
        try { return Long.parseLong(String.valueOf(o)); } catch (NumberFormatException e) { return d; }
    }

    private static String truncate(String s) {
        if (s == null) return "";
        return s.length() > 200 ? s.substring(0, 200) + "…" : s;
    }

    @Override public String configPathString() { return configPath().toString(); }
    @Override public Map<String, Object> loadConfig() { return loadConfigInternal(); }
    @Override public Map<String, Object> saveConfig(Map<String, Object> cfg) throws Exception { return saveConfigInternal(cfg); }
    @Override public boolean configured(Map<String, Object> cfg) { return configuredInternal(cfg); }
    @Override public Map<String, Object> pull(Map<String, Object> cfg) throws Exception { return pullInternal(cfg); }
    @Override public Map<String, Object> push(Map<String, Object> cfg, Map<String, Object> connections) throws Exception { return pushInternal(cfg, connections); }
}
