package ponto.application.usecase.timesheet;

import ponto.application.port.in.timesheet.GetBankSnapshotQuery;
import ponto.application.port.out.ReadCachePort;
import ponto.application.port.out.TimesheetRepository;
import ponto.application.port.out.TransactionPort;
import ponto.domain.model.common.CacheDomain;
import ponto.domain.model.common.Time;
import ponto.domain.model.company.Company;
import ponto.domain.model.timesheet.BankDay;
import ponto.domain.model.timesheet.BankPeriod;
import ponto.domain.model.timesheet.BankSnapshot;
import ponto.domain.model.timesheet.BankSummary;
import ponto.domain.model.timesheet.DayFlags;
import ponto.domain.model.timesheet.Holidays;
import ponto.domain.model.timesheet.PeriodSaldo;
import ponto.domain.model.timesheet.TimesheetRules;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.IntSupplier;
import java.util.function.Supplier;

public final class GetBankSnapshotInteractor implements GetBankSnapshotQuery {
    private final TransactionPort tx;
    private final TimesheetRepository repo;
    private final ReadCachePort cache;
    private final IntSupplier companyId;
    private final Holidays calendar;
    private final Supplier<Company> activeCompany;

    public GetBankSnapshotInteractor(TransactionPort tx, TimesheetRepository repo, ReadCachePort cache,
                                     IntSupplier companyId, Holidays calendar, Supplier<Company> activeCompany) {
        this.tx = tx;
        this.repo = repo;
        this.cache = cache;
        this.companyId = companyId;
        this.calendar = calendar;
        this.activeCompany = activeCompany;
    }

    @Override
    public int dailyMinutes() {
        return tx.execute(() -> TimesheetRules.dailyMinutes(activeCompany.get()));
    }

    @Override public BankSummary bank() { return bank(Time.month()); }

    @Override
    public BankSummary bank(YearMonth ym) {
        return tx.execute(() -> {
            LocalDate today = Time.today();
            Company c = activeCompany.get();
            BankPeriod period = BankPeriod.parse(c.bankPeriod());
            LocalDate first = period == BankPeriod.CONTINUOUS ? repo.min() : null;
            LocalDate from, to;
            if (period == BankPeriod.CONTINUOUS) {
                from = first == null ? today : first;
                to = today;
            } else {
                from = period.blockStart(ym).atDay(1);
                to = period.blockEnd(ym).atEndOfMonth();
            }
            LocalDate end = to.isAfter(today) ? today : to;
            Map<LocalDate, Long> mins = from.isAfter(end) ? Map.of() : TimesheetCalculations.dayMins(repo.between(from, end));
            DayFlags flags = repo.allFlags();
            return TimesheetCalculations.computeBank(period, ym, first, today, TimesheetRules.dailyMinutes(c),
                    TimesheetRules.toleranceMinutes(c), mins,
                    new HashSet<>(flags.faltas()), new HashSet<>(flags.normais()), calendar, calendar.extraDays());
        });
    }

    @Override
    public List<BankDay> bankDays(YearMonth ym) {
        return tx.execute(() -> {
            LocalDate today = Time.today();
            LocalDate from = ym.atDay(1), to = ym.atEndOfMonth();
            if (from.isAfter(today)) return List.of();
            Map<LocalDate, Long> mins = TimesheetCalculations.dayMins(repo.between(from, to));
            DayFlags flags = repo.allFlags();
            return TimesheetCalculations.computeBankDays(ym, today, mins,
                    new HashSet<>(flags.faltas()), new HashSet<>(flags.normais()), calendar, calendar.extraDays());
        });
    }

    @Override
    public List<PeriodSaldo> periods(YearMonth ym, int n) {
        return tx.execute(() -> {
            LocalDate today = Time.today();
            Company c = activeCompany.get();
            BankPeriod period = BankPeriod.parse(c.bankPeriod());
            LocalDate first = period == BankPeriod.CONTINUOUS ? repo.min() : null;
            LocalDate start, end;
            if (period == BankPeriod.CONTINUOUS) {
                start = first == null ? today : first;
                end = today;
            } else {
                start = period.blockStart(ym).minusMonths((long) Math.max(0, n - 1) * period.months()).atDay(1);
                end = period.blockEnd(ym).atEndOfMonth();
            }
            Map<LocalDate, Long> mins = start.isAfter(end) ? Map.of() : TimesheetCalculations.dayMins(repo.between(start, end));
            DayFlags flags = repo.allFlags();
            return TimesheetCalculations.computePeriods(period, ym, n, first, today, TimesheetRules.dailyMinutes(c),
                    TimesheetRules.toleranceMinutes(c), mins,
                    new HashSet<>(flags.faltas()), new HashSet<>(flags.normais()), calendar, calendar.extraDays());
        });
    }

    @Override
    public BankSnapshot snapshot(YearMonth ym, int historyMonths) {
        String key = "bank:" + Time.today() + ":" + ym + ":" + historyMonths;
        return cache.get(companyId.getAsInt(), CacheDomain.TIMESHEET, key, () -> tx.execute(() -> {
            LocalDate today = Time.today();
            Company c = activeCompany.get();
            BankPeriod period = BankPeriod.parse(c.bankPeriod());
            LocalDate first = period == BankPeriod.CONTINUOUS ? repo.min() : null;
            LocalDate start, to;
            if (period == BankPeriod.CONTINUOUS) {
                start = first == null ? today : first;
                to = today.isAfter(ym.atEndOfMonth()) ? today : ym.atEndOfMonth();
            } else {
                start = period.blockStart(ym).minusMonths((long) Math.max(0, historyMonths - 1) * period.months()).atDay(1);
                to = period.blockEnd(ym).atEndOfMonth();
            }
            Map<LocalDate, Long> mins = start.isAfter(to) ? Map.of() : TimesheetCalculations.dayMins(repo.between(start, to));
            DayFlags flags = repo.allFlags();
            Set<LocalDate> fl = new HashSet<>(flags.faltas());
            Set<LocalDate> nm = new HashSet<>(flags.normais());
            Set<LocalDate> extraOff = calendar.extraDays();
            int daily = TimesheetRules.dailyMinutes(c);
            int tol = TimesheetRules.toleranceMinutes(c);
            BankSummary b = TimesheetCalculations.computeBank(period, ym, first, today, daily, tol, mins, fl, nm, calendar, extraOff);
            List<BankDay> days = TimesheetCalculations.computeBankDays(ym, today, mins, fl, nm, calendar, extraOff);
            List<PeriodSaldo> periods = TimesheetCalculations.computePeriods(period, ym, historyMonths, first, today,
                    daily, tol, mins, fl, nm, calendar, extraOff);
            return new BankSnapshot(b, days, periods);
        }));
    }

    @Override
    public long monthSaldo(YearMonth ym) {
        return tx.execute(() -> {
            LocalDate today = Time.today();
            LocalDate from = ym.atDay(1), to = ym.atEndOfMonth();
            LocalDate end = to.isAfter(today) ? today : to;
            if (from.isAfter(end)) return 0L;
            DayFlags flags = repo.allFlags();
            Company c = activeCompany.get();
            return TimesheetCalculations.computeSaldoBetween(from, to, today, TimesheetRules.dailyMinutes(c),
                    TimesheetRules.toleranceMinutes(c), TimesheetCalculations.dayMins(repo.between(from, end)),
                    new HashSet<>(flags.faltas()), new HashSet<>(flags.normais()), calendar, calendar.extraDays());
        });
    }
}
