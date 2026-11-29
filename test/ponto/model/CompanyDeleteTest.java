package ponto.model;

import ponto.app.Service;
import ponto.infra.Assist;
import ponto.infra.Db;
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
            Service s = new Service(db);
            LocalDate dia = LocalDate.now();
            s.create(dia, LocalTime.of(9, 0), LocalTime.of(12, 0), "manhã", false, false, false);
            Assist off = new Assist(URI.create("http://127.0.0.1:9"), "x", false);
            s.gerarResumoDiario(dia, off);
            assertNotNull(((java.util.Map<?, ?>) s.diario(dia).get("digest")));

            var b = s.createCompany("Excluível", "", "8");
            s.activate(b.id());
            s.gerarResumoDiario(LocalDate.of(2026, 1, 2), off);
            // Company B has no entries, notes or cards — deletion should go ahead.
            s.deleteCompany(b.id());
            // The digest left over in the deleted company's rows is gone with it.
            int digests = countTable(db, "day_digest", b.id());
            assertEquals(0, digests);
        }
    }

    @Test void deletingCompanyWithHttpCollectionIsBlocked() {
        try (Db db = TestDb.open(dir)) {
            Service s = new Service(db);
            var b = s.createCompany("Comcoleções", "", "8");
            s.activate(b.id());
            s.saveHttpClientCollection("{\"collections\":[{\"id\":1,\"name\":\"x\",\"requests\":[]}]}");
            assertThrows(ponto.Bad.class, () -> s.deleteCompany(b.id()));
            // The company still exists.
            assertTrue(s.listCompanies().stream().anyMatch(c -> c.id() == b.id()));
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
