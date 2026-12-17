package ponto.application.port.in.vault;

import ponto.domain.model.vault.VaultMeta;

public interface SealVaultUseCase {
    VaultMeta execute(String kdf, String salt, int iterations, String check);
}
