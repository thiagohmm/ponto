package ponto.application.usecase.timesheet;

import ponto.application.port.in.timesheet.GenerateReportQuery;
import ponto.application.port.in.timesheet.GetBankSnapshotQuery;
import ponto.application.port.out.DatabaseInfoPort;
import ponto.application.port.out.TimesheetRepository;
import ponto.application.port.out.TransactionPort;
import ponto.domain.model.common.Str;
import ponto.domain.model.common.Time;
import ponto.domain.model.company.Company;
import ponto.domain.model.timesheet.DayFlags;
import ponto.domain.model.timesheet.Holidays;
import ponto.domain.model.timesheet.Period;
import ponto.domain.model.timesheet.Report;
import ponto.domain.model.timesheet.TimesheetRules;

import java.time.LocalDate;
import java.util.HashSet;
import java.util.function.Supplier;

public final class GenerateReportInteractor implements GenerateReportQuery {
    private final TransactionPort tx;
    private final TimesheetRepository repo;
    private final DatabaseInfoPort dbInfo;
    private final Holidays calendar;
    private final GetBankSnapshotQuery bankQuery;
    private final Supplier<Company> activeCompany;
    private final Supplier<String> who;

    public GenerateReportInteractor(TransactionPort tx, TimesheetRepository repo, DatabaseInfoPort dbInfo,
                                    Holidays calendar, GetBankSnapshotQuery bankQuery,
                                    Supplier<Company> activeCompany, Supplier<String> who) {
        this.tx = tx;
        this.repo = repo;
        this.dbInfo = dbInfo;
        this.calendar = calendar;
        this.bankQuery = bankQuery;
        this.activeCompany = activeCompany;
        this.who = who;
    }

    @Override
    public Report execute(LocalDate from, LocalDate to) {
        return tx.execute(() -> {
            LocalDate today = Time.today();
            String plano = (!from.isAfter(today) && !to.isBefore(today)) ? bankQuery.bank().planLabel() : "";
            LocalDate end = to.isAfter(today) ? today : to;
            long balance = 0;
            if (!from.isAfter(end)) {
                DayFlags flags = repo.allFlags();
                balance = TimesheetCalculations.computeSaldoBetween(from, to, today,
                        TimesheetRules.dailyMinutes(activeCompany.get()), TimesheetRules.toleranceMinutes(activeCompany.get()),
                        TimesheetCalculations.dayMins(repo.between(from, end)),
                        new HashSet<>(flags.faltas()), new HashSet<>(flags.normais()),
                        calendar, calendar.extraDays());
            }
            int faltas = (int) repo.flags("falta", "%").stream()
                    .filter(day -> !day.isBefore(from) && !day.isAfter(to)).count();
            var now = Time.stamp();
            String stamp = Str.d(now.toLocalDate()) + " " + Str.t(now.toLocalTime());
            return new Report(
                    new Report.Head(who.get(), activeCompany.get().name(),
                            TimesheetRules.maskDbUrl(dbInfo.url()), new Period(from, to), stamp),
                    repo.between(from, to), balance, faltas, plano);
        });
    }
}
