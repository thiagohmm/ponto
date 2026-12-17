package ponto.application.usecase.vault;

import ponto.application.port.in.vault.ImportVaultItemsUseCase;
import ponto.application.port.out.VaultRepository;
import ponto.domain.exception.VaultSealed;
import ponto.domain.model.vault.VaultDraft;
import ponto.domain.model.vault.VaultItem;
import java.util.List;

public final class ImportVaultItemsInteractor implements ImportVaultItemsUseCase {
    private final VaultRepository repo;
    public ImportVaultItemsInteractor(VaultRepository repo) { this.repo = repo; }
    @Override
    public List<VaultItem> execute(List<VaultDraft> drafts) {
        if (!drafts.isEmpty() && !repo.meta().sealed()) throw VaultSealed.neverCreated();
        return repo.createAll(drafts);
    }
}
