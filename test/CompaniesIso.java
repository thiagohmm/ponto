package ponto;


import ponto.domain.exception.Bad;
import ponto.domain.exception.Problema;
import ponto.adapter.out.persistence.Db;
import ponto.bootstrap.PontoApplication;
import ponto.application.port.in.timesheet.RegisterEntryUseCase;
import ponto.application.port.in.timesheet.UpdateEntryUseCase;
import ponto.domain.model.*;

import java.nio.file.Files;
import java.time.LocalDate;
import java.time.LocalTime;

/** Two companies must not share punches or notes. Run after compile. */
public final class CompaniesIso {
    public static void main(String[] args) throws Exception {
        var dbFile = java.nio.file.Path.of(args[0]);
        Files.deleteIfExists(dbFile);
        try (Db db = Db.open(args[0])) {
            PontoApplication s = new PontoApplication(db);
            var a = s.getCompany().active();
            s.registerEntry().execute(new RegisterEntryUseCase.Command(LocalDate.of(2026, 5, 20), LocalTime.of(8, 0), LocalTime.of(12, 0), "a", false, true, true));
            s.createNote().execute("nota A", "corpo A");
            s.updateConfig().execute(null, "01/01/2026", "6", false, x -> {});
            var b = s.createCompany().execute("Outra", "", "8");
            s.activateCompany().execute(b.id());
            s.registerEntry().execute(new RegisterEntryUseCase.Command(LocalDate.of(2026, 6, 1), LocalTime.of(9, 0), LocalTime.of(10, 0), "b", false, true, true));
            s.createNote().execute("nota B", "corpo B");
            if (s.listEntries().count() != 1) die("B count " + s.listEntries().count());
            if (!s.listNotes().execute("").getFirst().title().equals("nota B")) die("B notes");
            if (s.getBankSnapshot().dailyMinutes() != 480) die("B daily " + s.getBankSnapshot().dailyMinutes());
            try { s.listEntries().byId(1); die("B saw A's punch"); } catch (Problema ignored) {}
            s.activateCompany().execute(a.id());
            if (s.listEntries().count() != 1) die("A count " + s.listEntries().count());
            if (!s.listEntries().search("a").getFirst().just().equals("a")) die("A punch");
            if (!s.listNotes().execute("").getFirst().title().equals("nota A")) die("A notes");
            if (s.getBankSnapshot().dailyMinutes() != 360) die("A daily " + s.getBankSnapshot().dailyMinutes());
            try { s.deleteCompany().execute(a.id()); die("deleted company with data"); } catch (Bad ignored) {}
            try { s.deleteCompany().execute(b.id()); die("deleted other company with data"); } catch (Bad ignored) {}
            var day = LocalDate.of(2026, 6, 1);
            s.registerEntry().execute(new RegisterEntryUseCase.Command(day, LocalTime.of(10, 0), LocalTime.of(11, 0), "matching", false, true, true));
            s.registerEntry().execute(new RegisterEntryUseCase.Command(day.plusDays(1), LocalTime.of(10, 0), LocalTime.of(11, 0), "matching", false, true, true));
            if (s.listEntries().count("matching", "2026-06-01") != 1 || s.listEntries().listTotals("matching", "2026-06-01").mins() != 60)
                die("combined text date and search");
            var filtered = s.listEntries().filteredRange(day, day, "matching", 1, 0);
            if (filtered.total() != 1 || filtered.entries().size() != 1 || filtered.totals().mins() != 60)
                die("combined range and search totals");
            var paged = s.listEntries().filteredRange(day, day.plusDays(1), "matching", 1, 1);
            if (paged.total() != 2 || paged.entries().size() != 1 || paged.totals().mins() != 120)
                die("filtered totals must cover all pages");
            if (s.listEntries().filteredRange(day, day, "missing", 10, 0).total() != 0) die("empty search");
            s.activateCompany().execute(b.id());
            if (s.listEntries().filteredRange(day, day.plusDays(1), "matching", 10, 0).total() != 0)
                die("filtered range leaked another company");
            System.out.println("PASS  companies isolation + combined filters");
        }
    }

    private static void die(String m) {
        System.out.println("FAIL  " + m);
        System.exit(1);
    }
}
