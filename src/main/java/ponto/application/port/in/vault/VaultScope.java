package ponto.application.port.in.vault;

/** Inbound ports for the encrypted vault context. */
public interface VaultScope {
    SealVaultUseCase sealVault();
    CreateVaultItemUseCase createVaultItem();
    ImportVaultItemsUseCase importVaultItems();
    UpdateVaultItemUseCase updateVaultItem();
    DeleteVaultItemUseCase deleteVaultItem();
    WipeCompanyVaultUseCase wipeCompanyVault();
    RekeyVaultUseCase rekeyVault();
    GetVaultMetaQuery getVaultMeta();
    ListVaultItemsQuery listVaultItems();
    GetVaultItemQuery getVaultItem();
}
