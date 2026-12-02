package ponto.domain.model;

import ponto.adapter.out.persistence.Db;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import ponto.TestDb;
import ponto.bootstrap.PontoApplication;
import ponto.application.port.in.timesheet.RegisterEntryUseCase;
import ponto.application.port.in.timesheet.UpdateEntryUseCase;
import ponto.domain.model.*;
import ponto.domain.exception.NeedConfirm;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.LocalTime;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Overlap validation uses real date/time intervals: an entry crossing
 * midnight belongs to the span it covers, so it can collide with entries
 * on neighbouring days (plan A4).
 */
class OverlapTest {
    @TempDir Path dir;

    @Test void entryOnPreviousDayCrossingMidnightIsDetectedOverlapping() throws Exception {
        try (Db db = TestDb.open(dir)) {
            var s = new PontoApplication(db);
            LocalDate dia = LocalDate.of(2026, 10, 12); // Monday
            // Night before: 22:00 → 06:00 (ends on `dia` morning)
            s.registerEntry().execute(new RegisterEntryUseCase.Command(dia.minusDays(1), LocalTime.of(22, 0), LocalTime.of(6, 0), "",
                    false, true, false));
            // This morning on `dia`: 05:00 → 07:00 — must be flagged as overlap
            NeedConfirm e = assertThrows(NeedConfirm.class, () ->
                    s.registerEntry().execute(new RegisterEntryUseCase.Command(dia, LocalTime.of(5, 0), LocalTime.of(7, 0), "",
                            false, false, false)));
            assertEquals("overlap", e.code);
        }
    }

    @Test void entryCrossingMidnightOverlapsEntryOnNextDay() throws Exception {
        try (Db db = TestDb.open(dir)) {
            var s = new PontoApplication(db);
            LocalDate dia = LocalDate.of(2026, 10, 12);
            // Same day entry 00:30 → 08:00
            s.registerEntry().execute(new RegisterEntryUseCase.Command(dia.plusDays(1), LocalTime.of(0, 30), LocalTime.of(8, 0), "",
                    false, false, false));
            // Entry on `dia` crossing midnight into `dia+1`: 22:00 → 06:00 overlaps
            // (midnight confirmation required first, overlap check after it)
            NeedConfirm e = assertThrows(NeedConfirm.class, () ->
                    s.registerEntry().execute(new RegisterEntryUseCase.Command(dia, LocalTime.of(22, 0), LocalTime.of(6, 0), "",
                            false, true, false)));
            assertEquals("overlap", e.code);
        }
    }

    @Test void confirmedOverlapCrossingMidnightIsAllowed() throws Exception {
        try (Db db = TestDb.open(dir)) {
            var s = new PontoApplication(db);
            LocalDate dia = LocalDate.of(2026, 10, 12);
            s.registerEntry().execute(new RegisterEntryUseCase.Command(dia.minusDays(1), LocalTime.of(22, 0), LocalTime.of(6, 0), "",
                    false, true, false));
            // Overlap confirmed explicitly — no exception, entry created
            var entry = s.registerEntry().execute(new RegisterEntryUseCase.Command(dia, LocalTime.of(5, 0), LocalTime.of(7, 0), "",
                    false, false, true));
            assertNotNull(entry);
            assertTrue(entry.closed());
        }
    }

    @Test void sameDayOverlapIsStillDetected() throws Exception {
        try (Db db = TestDb.open(dir)) {
            var s = new PontoApplication(db);
            LocalDate dia = LocalDate.of(2026, 10, 12);
            s.registerEntry().execute(new RegisterEntryUseCase.Command(dia, LocalTime.of(8, 0), LocalTime.of(12, 0), "",
                    false, false, false));
            NeedConfirm e = assertThrows(NeedConfirm.class, () ->
                    s.registerEntry().execute(new RegisterEntryUseCase.Command(dia, LocalTime.of(10, 0), LocalTime.of(14, 0), "",
                            false, false, false)));
            assertEquals("overlap", e.code);
        }
    }
}
