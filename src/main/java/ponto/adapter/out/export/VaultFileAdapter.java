package ponto.adapter.out.export;

import ponto.application.port.out.VaultBackupPort;
import ponto.domain.model.vault.VaultPayload;

import javax.crypto.SecretKey;
import java.util.List;

/** Driven adapter implementing VaultBackupPort via the ponto-cofre/1 file format. */
public final class VaultFileAdapter implements VaultBackupPort {
    @Override
    public String write(SecretKey key, List<OpenRecord> items, String salt, int iterations) {
        List<VaultFile.Open> mapped = items.stream()
                .map(o -> new VaultFile.Open(o.plain(), o.revision()))
                .toList();
        return VaultFile.write(key, mapped, salt, iterations);
    }

    @Override
    public List<VaultPayload.Plain> read(String text, String passphrase) {
        return VaultFile.read(text, passphrase);
    }

    @Override
    public String defaultFileName(java.time.Instant at) {
        return VaultFile.fileName(at);
    }
}
