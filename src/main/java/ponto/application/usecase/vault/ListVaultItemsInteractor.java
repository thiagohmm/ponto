package ponto.application.usecase.vault;

import ponto.application.port.in.vault.ListVaultItemsQuery;
import ponto.application.port.out.VaultRepository;
import ponto.domain.model.vault.VaultItem;
import java.util.List;

public final class ListVaultItemsInteractor implements ListVaultItemsQuery {
    private final VaultRepository repo;
    public ListVaultItemsInteractor(VaultRepository repo) { this.repo = repo; }
    @Override public List<VaultItem> execute(Integer companyFilter) { return repo.list(companyFilter); }
}
