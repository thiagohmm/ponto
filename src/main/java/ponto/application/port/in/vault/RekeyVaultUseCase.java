package ponto.application.port.in.vault;

import ponto.domain.model.VaultMeta;
import ponto.domain.model.VaultRewrap;
import java.util.List;

public interface RekeyVaultUseCase {
    VaultMeta execute(String kdf, String salt, int iterations, String check, List<VaultRewrap> items);
}
