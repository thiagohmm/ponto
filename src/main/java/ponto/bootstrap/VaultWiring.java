package ponto.bootstrap;

import ponto.application.port.in.vault.*;
import ponto.application.port.out.VaultRepository;
import ponto.application.usecase.vault.*;

/** Composition root for the encrypted vault context. */
final class VaultWiring {

    private final SealVaultUseCase sealVault;
    private final CreateVaultItemUseCase createVaultItem;
    private final ImportVaultItemsUseCase importVaultItems;
    private final UpdateVaultItemUseCase updateVaultItem;
    private final DeleteVaultItemUseCase deleteVaultItem;
    private final WipeCompanyVaultUseCase wipeCompanyVault;
    private final RekeyVaultUseCase rekeyVault;
    private final GetVaultMetaQuery getVaultMeta;
    private final ListVaultItemsQuery listVaultItems;
    private final GetVaultItemQuery getVaultItem;

    VaultWiring(VaultRepository repo) {
        this.sealVault = new SealVaultInteractor(repo);
        this.createVaultItem = new CreateVaultItemInteractor(repo);
        this.importVaultItems = new ImportVaultItemsInteractor(repo);
        this.updateVaultItem = new UpdateVaultItemInteractor(repo);
        this.deleteVaultItem = new DeleteVaultItemInteractor(repo);
        this.wipeCompanyVault = new WipeCompanyVaultInteractor(repo);
        this.rekeyVault = new RekeyVaultInteractor(repo);
        this.getVaultMeta = new GetVaultMetaInteractor(repo);
        this.listVaultItems = new ListVaultItemsInteractor(repo);
        this.getVaultItem = new GetVaultItemInteractor(repo);
    }

    SealVaultUseCase sealVault() { return sealVault; }
    CreateVaultItemUseCase createVaultItem() { return createVaultItem; }
    ImportVaultItemsUseCase importVaultItems() { return importVaultItems; }
    UpdateVaultItemUseCase updateVaultItem() { return updateVaultItem; }
    DeleteVaultItemUseCase deleteVaultItem() { return deleteVaultItem; }
    WipeCompanyVaultUseCase wipeCompanyVault() { return wipeCompanyVault; }
    RekeyVaultUseCase rekeyVault() { return rekeyVault; }
    GetVaultMetaQuery getVaultMeta() { return getVaultMeta; }
    ListVaultItemsQuery listVaultItems() { return listVaultItems; }
    GetVaultItemQuery getVaultItem() { return getVaultItem; }
}
