package ponto.tools.http.application.port.in;

import java.util.List;

public interface ManageKeychainSecretUseCase {
    boolean available();
    void put(String key, String value);
    void delete(String key);
    String resolveSecrets(String text, List<String> secretKeys);
}
