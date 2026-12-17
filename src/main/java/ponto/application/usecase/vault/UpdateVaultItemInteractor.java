package ponto.application.usecase.vault;

import ponto.application.port.in.vault.UpdateVaultItemUseCase;
import ponto.application.port.out.VaultRepository;
import ponto.domain.model.vault.VaultItem;

public final class UpdateVaultItemInteractor implements UpdateVaultItemUseCase {
    private final VaultRepository repo;
    public UpdateVaultItemInteractor(VaultRepository repo) { this.repo = repo; }
    @Override
    public VaultItem execute(int id, String blob, int revision) {
        return repo.update(id, blob, revision);
    }
}
