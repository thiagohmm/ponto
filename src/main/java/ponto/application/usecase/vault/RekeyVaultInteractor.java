package ponto.application.usecase.vault;

import ponto.application.port.in.vault.RekeyVaultUseCase;
import ponto.application.port.out.VaultRepository;
import ponto.domain.exception.VaultSealed;
import ponto.domain.model.vault.VaultMeta;
import ponto.domain.model.vault.VaultRewrap;
import java.util.List;

public final class RekeyVaultInteractor implements RekeyVaultUseCase {
    private final VaultRepository repo;
    public RekeyVaultInteractor(VaultRepository repo) { this.repo = repo; }
    @Override
    public VaultMeta execute(String kdf, String salt, int iterations, String check, List<VaultRewrap> items) {
        if (!repo.meta().sealed()) throw VaultSealed.neverCreated();
        return repo.rekey(kdf, salt, iterations, check, items);
    }
}
