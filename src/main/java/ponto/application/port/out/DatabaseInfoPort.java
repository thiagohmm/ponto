package ponto.application.port.out;

import java.nio.file.Path;

/** Outbound port for database health, metadata and maintenance operations. */
public interface DatabaseInfoPort {
    boolean healthy();
    String url();
    String version();
    void vacuum();
    Path storageDir();
    int companyId();
}
