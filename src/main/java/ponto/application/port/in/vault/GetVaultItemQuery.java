package ponto.application.port.in.vault;

import ponto.domain.model.vault.VaultItem;

public interface GetVaultItemQuery {
    VaultItem byId(int id);
}
