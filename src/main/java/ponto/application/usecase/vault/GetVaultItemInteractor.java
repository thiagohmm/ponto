package ponto.application.usecase.vault;

import ponto.application.port.in.vault.GetVaultItemQuery;
import ponto.application.port.out.VaultRepository;
import ponto.domain.model.vault.VaultItem;

public final class GetVaultItemInteractor implements GetVaultItemQuery {
    private final VaultRepository repo;
    public GetVaultItemInteractor(VaultRepository repo) { this.repo = repo; }
    @Override public VaultItem byId(int id) { return repo.byId(id); }
}
