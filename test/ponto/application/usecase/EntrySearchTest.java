package ponto.application.usecase;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import ponto.TestDb;
import ponto.adapter.out.persistence.Db;
import ponto.application.port.in.timesheet.RegisterEntryUseCase;
import ponto.bootstrap.PontoApplication;
import ponto.domain.model.timesheet.Entry;

import java.nio.file.Path;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Justification search across every day ({@code Repo.search}): case- and
 * accent-insensitive, every term required in any order, LIKE metacharacters
 * literal, scoped to the active company.
 */
class EntrySearchTest {
    @TempDir Path dir;

    private static void punch(PontoApplication s, LocalDate dia, String just) {
        s.registerEntry().execute(new RegisterEntryUseCase.Command(
                dia, LocalTime.of(8, 0), LocalTime.of(12, 0), just, false, false, false));
    }

    @Test
    void searchIsCaseAndAccentInsensitiveAndSpansEveryDay() {
        try (Db db = TestDb.open(dir)) {
            PontoApplication s = new PontoApplication(db);
            punch(s, LocalDate.of(2026, 3, 2), "Gmud na linha 3");
            punch(s, LocalDate.of(2026, 3, 3), "GMUD Manutenção");
            punch(s, LocalDate.of(2026, 4, 1), "reunião sem termo");

            List<Entry> gmud = s.listEntries().search("gmud");
            assertEquals(2, gmud.size(), "Gmud == GMUD regardless of case");
            assertEquals(2, s.listEntries().search("GMUD").size());
            assertEquals(1, s.listEntries().search("manutencao").size(), "accents are folded away");
            assertEquals(1, s.listEntries().search("MANUTENÇÃO").size());
            assertTrue(gmud.stream().map(Entry::dia).distinct().count() == 2, "matches live on different days");
            assertTrue(s.listEntries().search("xyz").isEmpty());
            assertTrue(s.listEntries().search("  ").isEmpty(), "a blank query matches nothing");
        }
    }

    @Test
    void everyTermMustAppearInAnyOrder() {
        try (Db db = TestDb.open(dir)) {
            PontoApplication s = new PontoApplication(db);
            punch(s, LocalDate.of(2026, 3, 2), "troca de peça GMUD com ação emergencial");
            punch(s, LocalDate.of(2026, 3, 3), "ação só");

            assertEquals(1, s.listEntries().search("gmud ação").size());
            assertEquals(1, s.listEntries().search("AÇÃO GMUD").size(), "order is irrelevant");
            assertEquals(0, s.listEntries().search("gmud crash").size(), "a missing term refuses the row");
        }
    }

    @Test
    void likeMetacharactersStayLiteral() {
        try (Db db = TestDb.open(dir)) {
            PontoApplication s = new PontoApplication(db);
            punch(s, LocalDate.of(2026, 3, 2), "meta 100% batida");
            punch(s, LocalDate.of(2026, 3, 3), "meta batida");

            assertEquals(1, s.listEntries().search("100%").size(), "% is not a wildcard");
            assertEquals(1, s.listEntries().search("100% batida").size());
        }
    }

    @Test
    void searchIsScopedToTheActiveCompany() {
        try (Db db = TestDb.open(dir)) {
            PontoApplication root = new PontoApplication(db);
            int a = root.companyId();
            int b = root.createCompany().execute("Outra", "", "8", "", "").id();
            PontoApplication sa = root.forCompany(a);
            PontoApplication sb = root.forCompany(b);
            punch(sa, LocalDate.of(2026, 3, 2), "GMUD da empresa A");

            assertEquals(1, sa.listEntries().search("gmud").size());
            assertTrue(sb.listEntries().search("gmud").isEmpty(), "the other company stays invisible");
        }
    }
}
