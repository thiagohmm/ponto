package ponto.application.port.out;

import ponto.domain.model.vault.VaultPayload;

import javax.crypto.SecretKey;
import java.time.Instant;
import java.util.List;

/** Outbound port for reading and writing sealed vault backup files (ponto-cofre/1). */
public interface VaultBackupPort {
    String FORMAT = "ponto-cofre/1";
    record OpenRecord(VaultPayload.Plain plain, int revision) { }
    String write(SecretKey key, List<OpenRecord> items, String salt, int iterations);
    List<VaultPayload.Plain> read(String text, String passphrase);
    String defaultFileName(Instant at);
}
