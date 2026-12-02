package ponto.application.usecase.vault;

import ponto.application.port.in.vault.DeleteVaultItemUseCase;
import ponto.application.port.out.VaultRepository;

public final class DeleteVaultItemInteractor implements DeleteVaultItemUseCase {
    private final VaultRepository repo;
    public DeleteVaultItemInteractor(VaultRepository repo) { this.repo = repo; }
    @Override public void execute(int id) { repo.delete(id); }
}
