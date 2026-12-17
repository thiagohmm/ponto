package ponto.application.port.in.vault;

import ponto.domain.model.vault.VaultDraft;
import ponto.domain.model.vault.VaultItem;
import java.util.List;

public interface ImportVaultItemsUseCase {
    List<VaultItem> execute(List<VaultDraft> drafts);
}
