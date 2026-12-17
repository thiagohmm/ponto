package ponto.application.usecase.vault;

import ponto.application.port.in.vault.CreateVaultItemUseCase;
import ponto.application.port.out.VaultRepository;
import ponto.domain.exception.VaultSealed;
import ponto.domain.model.vault.VaultItem;

public final class CreateVaultItemInteractor implements CreateVaultItemUseCase {
    private final VaultRepository repo;
    public CreateVaultItemInteractor(VaultRepository repo) { this.repo = repo; }
    @Override
    public VaultItem execute(int companyId, String blob) {
        if (!repo.meta().sealed()) throw VaultSealed.neverCreated();
        return repo.create(companyId, blob);
    }
}
