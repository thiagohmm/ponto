package ponto.tools.http.application.usecase;

import ponto.tools.http.application.port.in.ManageKeychainSecretUseCase;
import ponto.tools.shared.application.port.out.SecretStorePort;

import java.util.List;
import java.util.regex.Pattern;

public final class KeychainSecretInteractor implements ManageKeychainSecretUseCase {
    private final SecretStorePort secrets;

    public KeychainSecretInteractor(SecretStorePort secrets) {
        this.secrets = secrets;
    }

    @Override public boolean available() { return secrets.available(); }
    @Override public void put(String key, String value) { secrets.put(SecretStorePort.HTTP_SERVICE, key, value); }
    @Override public void delete(String key) { secrets.delete(SecretStorePort.HTTP_SERVICE, key); }

    @Override
    public String resolveSecrets(String text, List<String> secretKeys) {
        if (text == null || secretKeys == null || secretKeys.isEmpty()) return text;
        String out = text;
        for (String key : secretKeys) {
            if (key == null || key.isBlank()) continue;
            String secret = secrets.get(SecretStorePort.HTTP_SERVICE, key);
            if (secret == null || secret.isEmpty()) {
                throw new IllegalArgumentException("Secret não encontrado no cofre: " + key);
            }
            out = out.replaceAll("\\{\\{\\s*" + Pattern.quote(key) + "\\s*\\}\\}", java.util.regex.Matcher.quoteReplacement(secret));
        }
        return out;
    }
}
