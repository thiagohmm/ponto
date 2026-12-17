package ponto.application.usecase.vault;

import ponto.application.port.in.vault.SealVaultUseCase;
import ponto.application.port.out.VaultRepository;
import ponto.domain.model.vault.VaultMeta;

public final class SealVaultInteractor implements SealVaultUseCase {
    private final VaultRepository repo;
    public SealVaultInteractor(VaultRepository repo) { this.repo = repo; }
    @Override
    public VaultMeta execute(String kdf, String salt, int iterations, String check) {
        return repo.create(kdf, salt, iterations, check);
    }
}
