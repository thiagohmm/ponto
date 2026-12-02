package ponto.adapter.in.web;

import ponto.adapter.out.persistence.Db;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import ponto.TestDb;
import ponto.domain.model.*;
import ponto.bootstrap.PontoApplication;
import ponto.application.port.in.timesheet.RegisterEntryUseCase;
import ponto.application.port.in.timesheet.UpdateEntryUseCase;
import ponto.domain.model.*;
import ponto.adapter.in.web.Json3;
import java.nio.file.Path;
import java.net.URI;
import java.net.http.*;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * The HTTP contract for /api/bank must classify every day kind: weekend,
 * holiday, facultative (optional), personal off, missing punch and the
 * manual normal flag — without re-parsing the calendar's text.
 */
class BankDayKindTest {
    @TempDir Path dir;
    private final HttpClient client = HttpClient.newHttpClient();

    @Test void bankContractClassifiesEveryDayKind() throws Exception {
        try (Db db = TestDb.open(dir)) {
            var service = new PontoApplication(db);
            // Use a month where 2026 has clear known dates.
            String ym = "2026-10";
            var app = new Web(service, 0).application().start("127.0.0.1", 0);
            try {
                String base = "http://127.0.0.1:" + app.port();
                var res = client.send(HttpRequest.newBuilder(
                                URI.create(base + "/api/bank?ym=" + ym + "&companyId=" + service.companyId())).GET().build(),
                        HttpResponse.BodyHandlers.ofString());
                assertEquals(200, res.statusCode());
                @SuppressWarnings("unchecked")
                Map<String, Object> body = new Json3().fromJsonString(res.body(), Map.class);
                @SuppressWarnings("unchecked")
                List<Map<String, Object>> days = (List<Map<String, Object>>) body.get("days");
                assertNotNull(days);

                Map<LocalDate, Map<String, Object>> byDay = new HashMap<>();
                for (var d : days) byDay.put(LocalDate.parse((String) d.get("diaIso")), d);

                // Sunday 2026-10-04: plain weekend
                var sunday = byDay.get(LocalDate.of(2026, 10, 4));
                assertNotNull(sunday);
                assertEquals("weekend", sunday.get("kind"));
                assertFalse((Boolean) sunday.get("falta"));

                // Saturday 2026-10-10: plain weekend
                var saturday = byDay.get(LocalDate.of(2026, 10, 10));
                assertNotNull(saturday);
                assertEquals("weekend", saturday.get("kind"));

                // Monday 2026-10-12: holiday "Nossa Senhora Aparecida"
                var adays = byDay.get(LocalDate.of(2026, 10, 12));
                assertNotNull(adays);
                assertEquals("holiday", adays.get("kind"));

                // A working day, e.g. Wednesday 2026-10-07
                var work = byDay.get(LocalDate.of(2026, 10, 7));
                assertNotNull(work);
                assertEquals("work", work.get("kind"));

                // Counts: the month must have at least one weekend, one holiday,
                // one work day.
                long workDays = days.stream().filter(d -> "work".equals(d.get("kind"))).count();
                long weekendDays = days.stream().filter(d -> "weekend".equals(d.get("kind"))).count();
                long holidayDays = days.stream().filter(d -> "holiday".equals(d.get("kind"))).count();
                assertTrue(workDays > 0);
                assertTrue(weekendDays >= 2);
                assertTrue(holidayDays >= 1);
            } finally {
                app.stop();
            }
        }
    }

    @Test void bankContractAppliesPersonalOffAndNormalFlag() throws Exception {
        try (Db db = TestDb.open(dir)) {
            var service = new PontoApplication(db);
            String ym = "2026-10";
            // Personal off on Wednesday 2026-10-07 (a work day)
            service.updateCompany().execute(service.companyId(), "default", "2026-10-07", "8");
            // Normal mark on a weekend
            service.setDayFlag().setNormal(LocalDate.of(2026, 10, 4), true);

            var app = new Web(service, 0).application().start("127.0.0.1", 0);
            try {
                String base = "http://127.0.0.1:" + app.port();
                var res = client.send(HttpRequest.newBuilder(
                                URI.create(base + "/api/bank?ym=" + ym + "&companyId=" + service.companyId())).GET().build(),
                        HttpResponse.BodyHandlers.ofString());
                assertEquals(200, res.statusCode());
                @SuppressWarnings("unchecked")
                Map<String, Object> body = new Json3().fromJsonString(res.body(), Map.class);
                @SuppressWarnings("unchecked")
                List<Map<String, Object>> days = (List<Map<String, Object>>) body.get("days");
                Map<LocalDate, Map<String, Object>> byDay = new HashMap<>();
                for (var d : days) byDay.put(LocalDate.parse((String) d.get("diaIso")), d);

                // Personal off on a work day
                var own = byDay.get(LocalDate.of(2026, 10, 7));
                assertNotNull(own);
                assertEquals("off", own.get("kind"));

                // Normal mark makes the weekend work-like
                var weekend = byDay.get(LocalDate.of(2026, 10, 4));
                assertNotNull(weekend);
                assertEquals("work", weekend.get("kind"));
                assertTrue((Boolean) weekend.get("normal"));
            } finally {
                app.stop();
            }
        }
    }
}
