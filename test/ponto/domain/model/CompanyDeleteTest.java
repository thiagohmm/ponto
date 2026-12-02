package ponto.domain.model;

import ponto.bootstrap.PontoApplication;
import ponto.application.port.in.timesheet.RegisterEntryUseCase;
import ponto.application.port.in.timesheet.UpdateEntryUseCase;
import ponto.domain.model.*;
import ponto.adapter.out.ai.Assist;
import ponto.adapter.out.persistence.Db;
import ponto.TestDb;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.URI;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.LocalTime;

import static org.junit.jupiter.api.Assertions.*;

class CompanyDeleteTest {
    @TempDir Path dir;

    @Test void deletingCompanyRemovesDerivedDigest() {
        try (Db db = TestDb.open(dir)) {
            PontoApplication s = new PontoApplication(db);
            LocalDate dia = LocalDate.now();
            s.registerEntry().execute(new RegisterEntryUseCase.Command(dia, LocalTime.of(9, 0), LocalTime.of(12, 0), "manhã", false, false, false));
            Assist off = new Assist(URI.create("http://127.0.0.1:9"), "x", false);
            s.generateDailyDigest().execute(dia, off);
            assertNotNull(((java.util.Map<?, ?>) s.getDailySnapshot().execute(dia).get("digest")));

            var b = s.createCompany().execute("Excluível", "", "8");
            s.activateCompany().execute(b.id());
            s.generateDailyDigest().execute(LocalDate.of(2026, 1, 2), off);
            // Company B has no entries, notes or cards — deletion should go ahead.
            s.deleteCompany().execute(b.id());
            // The digest left over in the deleted company's rows is gone with it.
            int digests = countTable(db, "day_digest", b.id());
            assertEquals(0, digests);
        }
    }

    @Test void deletingCompanyWithHttpCollectionIsBlocked() {
        try (Db db = TestDb.open(dir)) {
            PontoApplication s = new PontoApplication(db);
            var b = s.createCompany().execute("Comcoleções", "", "8");
            s.activateCompany().execute(b.id());
            s.saveHttpClientCollection().execute("{\"collections\":[{\"id\":1,\"name\":\"x\",\"requests\":[]}]}");
            assertThrows(ponto.domain.exception.Bad.class, () -> s.deleteCompany().execute(b.id()));
            // The company still exists.
            assertTrue(s.listCompanies().execute().stream().anyMatch(c -> c.id() == b.id()));
        }
    }

    private int countTable(Db db, String table, int companyId) {
        return db.transaction(() -> {
            try (var q = db.conn().prepareStatement("SELECT count(*) FROM " + table + " WHERE company_id=?")) {
                q.setInt(1, companyId);
                try (var rs = q.executeQuery()) {
                    rs.next();
                    return rs.getInt(1);
                }
            } catch (java.sql.SQLException e) {
                throw new IllegalStateException(e);
            }
        });
    }
}
