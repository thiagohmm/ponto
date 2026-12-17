package ponto.application.port.out;

import ponto.domain.model.vault.VaultDraft;
import ponto.domain.model.vault.VaultItem;
import ponto.domain.model.vault.VaultMeta;
import ponto.domain.model.vault.VaultRewrap;

import java.util.List;

/** Outbound port for zero-knowledge password vault blob storage. */
public interface VaultRepository {
    VaultMeta meta();
    VaultMeta create(String kdf, String salt, int iterations, String check);
    List<VaultItem> list(Integer companyFilter);
    VaultItem byId(int id);
    VaultItem create(int companyId, String blob);
    VaultItem update(int id, String blob, int revision);
    void delete(int id);
    VaultMeta rekey(String kdf, String salt, int iterations, String check, List<VaultRewrap> items);
    List<VaultItem> createAll(List<VaultDraft> drafts);
    int count();
    int countCompany(int companyId);
    List<Integer> idsOf(int companyId);
}
