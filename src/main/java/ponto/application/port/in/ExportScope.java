package ponto.application.port.in;

import ponto.application.port.out.ReportExporterPort;
import ponto.application.port.out.VaultBackupPort;

/** Inbound ports for the report export and vault backup contexts. */
public interface ExportScope {
    ReportExporterPort reportExporter();
    VaultBackupPort vaultBackup();
}
