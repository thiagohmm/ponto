package ponto.application.port.in.vault;

import ponto.domain.model.vault.VaultItem;

public interface UpdateVaultItemUseCase {
    VaultItem execute(int id, String blob, int revision);
}
