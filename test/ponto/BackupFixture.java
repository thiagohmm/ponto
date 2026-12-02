package ponto;

import ponto.adapter.out.persistence.Db;
import ponto.bootstrap.PontoApplication;
import ponto.application.port.in.timesheet.RegisterEntryUseCase;
import ponto.application.port.in.timesheet.UpdateEntryUseCase;
import ponto.domain.model.*;

import java.nio.file.Path;

/**
 * Test fixture for test/test_backup.py: creates the current schema (via Migrations,
 * through the app itself, exactly as production does) plus a real note in the
 * database/schema pointed to by the given JDBC URL.
 *
 *   java -cp <classes> ponto.BackupFixture <jdbc-url>
 */
public final class BackupFixture {
    public static void main(String[] args) {
        if (args.length < 1) { System.out.println("x need <jdbc-url>"); System.exit(2); }
        try (Db db = Db.open(Path.of(System.getProperty("java.io.tmpdir")), args[0])) {
            new PontoApplication(db).createNote().execute("nota de backup", "corpo preservado pelo backup");
            System.out.println("fixture ok");
        }
    }
}
