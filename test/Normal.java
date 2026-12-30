package ponto;

import ponto.adapter.out.persistence.Db;
import ponto.bootstrap.PontoApplication;
import ponto.application.port.in.timesheet.RegisterEntryUseCase;
import ponto.application.port.in.timesheet.UpdateEntryUseCase;


import java.time.LocalDate;
import java.time.LocalTime;
import java.time.YearMonth;

/**
 * The "dia normal" flag of the banco de horas: a day off marked normal is
 * ruled as a working day (batido - jornada), an empty one stays silent, the
 * falta still wins, and the plan counts the day again. The checks use past
 * national holidays so the result does not drift with today's date. Run by
 * test/smoke.sh:
 *
 *   java -cp target/classes:$(cat target/cp.txt):target/test-out ponto.Normal <db>
 */
public final class Normal {

    private static int ok = 0, bad = 0;

    public static void main(String[] args) throws Exception {
        if (args.length < 1) { System.out.println("x   need <db>"); System.exit(2); }
        var dbFile = java.nio.file.Path.of(args[0]);
        if (dbFile.toFile().exists()) java.nio.file.Files.deleteIfExists(dbFile);
        try (Db db = Db.open(args[0])) {
            PontoApplication s = new PontoApplication(db);
            s.updateConfig().execute(null, null, "8", false, x -> { });

            LocalDate natl = LocalDate.of(2024, 12, 25);   // Christmas national
            LocalDate eve = LocalDate.of(2024, 12, 24);    // optional (Christmas Eve)
            LocalDate sat = LocalDate.of(2024, 12, 28);    // a plain Saturday
            LocalDate ny = LocalDate.of(2025, 1, 1);       // New Year

            // a day off banks everything until marked normal
            s.registerEntry().execute(new RegisterEntryUseCase.Command(natl, LocalTime.of(8, 0), LocalTime.of(18, 0), "feriado trabalhado", false, true, true));
            check("feriado 10h desmarcado: tudo banco (+10:00)", s.getBankSnapshot().monthSaldo(YearMonth.of(2024, 12)) == 600);
            s.setDayFlag().setNormal(natl, true);
            check("feriado 10h marcado normal: batido - jornada (+2:00)", s.getBankSnapshot().monthSaldo(YearMonth.of(2024, 12)) == 120);
            check("flag visível no dia", s.getDayDetails().normal(natl));

            // an empty day off marked normal contributes nothing
            s.setDayFlag().setNormal(eve, true);
            check("dia off vazio marcado: saldo imutável", s.getBankSnapshot().monthSaldo(YearMonth.of(2024, 12)) == 120);
            s.setDayFlag().setNormal(sat, true);
            check("sábado vazio marcado: saldo imutável", s.getBankSnapshot().monthSaldo(YearMonth.of(2024, 12)) == 120);

            // with punches, the falta still wins over the normal flag
            s.registerEntry().execute(new RegisterEntryUseCase.Command(ny, LocalTime.of(8, 0), LocalTime.of(10, 0), "feriado curto", false, true, true));
            check("jan: feriado 2h desmarcado (+2:00)", s.getBankSnapshot().monthSaldo(YearMonth.of(2025, 1)) == 120);
            s.setDayFlag().setNormal(ny, true);
            s.setDayFlag().setFalta(ny, true);
            check("falta ganha da normal: batido - jornada", s.getBankSnapshot().monthSaldo(YearMonth.of(2025, 1)) == 120 - 480);

            check("warn fala da falta", s.getDayDetails().normalWarn(ny).contains("falta ganha"));
            check("warn em dia útil", s.getDayDetails().normalWarn(LocalDate.of(2025, 1, 2)).contains("não é dia off"));
            check("warn em dia off", s.getDayDetails().normalWarn(eve).contains("pagam a jornada"));

            // tolerância legal (CLT art. 58 §1º + TST Súmula 366), simétrica:
            // saldo do dia dentro de ±5 min vale 0; passou do 5º, os inteiros contam
            s.registerEntry().execute(new RegisterEntryUseCase.Command(LocalDate.of(2015, 1, 5), LocalTime.of(8, 0), LocalTime.of(16, 4), "8h04", false, true, true));
            check("+4 min é tolerância: nada de extra", s.getBankSnapshot().monthSaldo(YearMonth.of(2015, 1)) == 0);
            s.registerEntry().execute(new RegisterEntryUseCase.Command(LocalDate.of(2015, 1, 6), LocalTime.of(8, 0), LocalTime.of(16, 7), "8h07", false, true, true));
            check("+7 min: os 7 inteiros (regra do 6º minuto)", s.getBankSnapshot().monthSaldo(YearMonth.of(2015, 1)) == 7);
            s.registerEntry().execute(new RegisterEntryUseCase.Command(LocalDate.of(2015, 1, 7), LocalTime.of(8, 0), LocalTime.of(15, 55), "7h55", false, true, true));
            check("-5 min é tolerância: nada descontado", s.getBankSnapshot().monthSaldo(YearMonth.of(2015, 1)) == 7);
            s.registerEntry().execute(new RegisterEntryUseCase.Command(LocalDate.of(2015, 1, 8), LocalTime.of(8, 0), LocalTime.of(15, 54), "7h54", false, true, true));
            check("-6 min: os 6 inteiros descontados", s.getBankSnapshot().monthSaldo(YearMonth.of(2015, 1)) == 1);
            LocalDate faltaMin = LocalDate.of(2015, 1, 12);
            s.registerEntry().execute(new RegisterEntryUseCase.Command(faltaMin, LocalTime.of(8, 0), LocalTime.of(15, 56), "7h56", false, true, true));
            s.setDayFlag().setFalta(faltaMin, true);
            check("falta: sem tolerância (batido - jornada)", s.getBankSnapshot().monthSaldo(YearMonth.of(2015, 1)) == 1 - 4);
            check("overtime() seguiu a mesma regra", s.listEntries().overtime(null, "01/2015") == 1 - 4);

            // the plan counts a flagged day off as a workday again —
            // remaining/plan only exist for fixed periods, so switch to monthly
            var comp = s.getCompany().active();
            s.updateCompany().execute(comp.id(), comp.name(), comp.off(), comp.daily(), "monthly", null);
            YearMonth ym = YearMonth.now();
            long before = s.getBankSnapshot().bank(ym).remaining();
            int flagged = 0;
            for (LocalDate d = LocalDate.now(); !d.isAfter(ym.atEndOfMonth()); d = d.plusDays(1)) {
                if (!s.getDayDetails().holiday(d).isEmpty() && !s.getDayDetails().falta(d)) {
                    s.setDayFlag().setNormal(d, true);
                    flagged++;
                }
            }
            check("plano: " + flagged + " dia(s) off marcado(s) entram em remaining",
                  flagged == 0 || s.getBankSnapshot().bank(ym).remaining() == before + flagged);

            // the flag strip needs the whole month, future days included
            check("bankDays traz o mês inteiro (futuro incluso)",
                  s.getBankSnapshot().bankDays(ym).size() == ym.lengthOfMonth());
        }
        if (bad > 0) { System.out.println("FAIL  normal  " + bad + " check(s) falharam"); System.exit(1); }
        System.out.println("PASS  normal  " + ok + " checks");
    }

    private static void check(String what, boolean held) {
        if (held) { ok++; System.out.println("  ok  " + what); }
        else { bad++; System.out.println("  x   " + what); }
    }
}
