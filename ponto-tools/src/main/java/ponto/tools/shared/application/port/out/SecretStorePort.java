package ponto.tools.shared.application.port.out;

/**
 * Outbound port for OS keychain access (macOS Keychain, Windows Credential Manager,
 * Linux libsecret/Secret Service). Shared by both ponto-http and ponto-sql.
 */
public interface SecretStorePort {
    String HTTP_SERVICE = "ponto-http";
    String SQL_SERVICE = "ponto-sql";

    boolean available();
    String get(String service, String account);
    void put(String service, String account, String secret);
    void delete(String service, String account);
}
