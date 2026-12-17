package ponto.application.port.in.vault;

import ponto.domain.model.vault.VaultMeta;

public interface GetVaultMetaQuery {
    VaultMeta execute();
    int count();
    int countCompany(int companyId);
}
