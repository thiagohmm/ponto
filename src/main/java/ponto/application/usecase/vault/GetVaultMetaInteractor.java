package ponto.application.usecase.vault;

import ponto.application.port.in.vault.GetVaultMetaQuery;
import ponto.application.port.out.VaultRepository;
import ponto.domain.model.vault.VaultMeta;

public final class GetVaultMetaInteractor implements GetVaultMetaQuery {
    private final VaultRepository repo;
    public GetVaultMetaInteractor(VaultRepository repo) { this.repo = repo; }
    @Override public VaultMeta execute() { return repo.meta(); }
    @Override public int count() { return repo.count(); }
    @Override public int countCompany(int companyId) { return repo.countCompany(companyId); }
}
