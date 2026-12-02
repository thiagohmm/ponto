package ponto.application.usecase.vault;

import ponto.application.port.in.vault.WipeCompanyVaultUseCase;
import ponto.application.port.out.VaultRepository;

public final class WipeCompanyVaultInteractor implements WipeCompanyVaultUseCase {
    private final VaultRepository repo;
    public WipeCompanyVaultInteractor(VaultRepository repo) { this.repo = repo; }
    @Override
    public int execute(int companyId) {
        int n = 0;
        for (int id : repo.idsOf(companyId)) { repo.delete(id); n++; }
        return n;
    }
}
