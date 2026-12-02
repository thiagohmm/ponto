package ponto.application.port.in.vault;

import ponto.domain.model.VaultDraft;
import ponto.domain.model.VaultItem;
import java.util.List;

public interface ImportVaultItemsUseCase {
    List<VaultItem> execute(List<VaultDraft> drafts);
}
