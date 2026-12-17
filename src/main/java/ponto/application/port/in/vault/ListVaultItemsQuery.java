package ponto.application.port.in.vault;

import ponto.domain.model.vault.VaultItem;
import java.util.List;

public interface ListVaultItemsQuery {
    List<VaultItem> execute(Integer companyFilter);
}
