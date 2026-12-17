package ponto.application.port.in.vault;

import ponto.domain.model.vault.VaultMeta;
import ponto.domain.model.vault.VaultRewrap;
import java.util.List;

public interface RekeyVaultUseCase {
    VaultMeta execute(String kdf, String salt, int iterations, String check, List<VaultRewrap> items);
}
