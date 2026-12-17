package ponto.application.port.in.vault;

import ponto.domain.model.vault.VaultItem;

public interface CreateVaultItemUseCase {
    VaultItem execute(int companyId, String blob);
}
