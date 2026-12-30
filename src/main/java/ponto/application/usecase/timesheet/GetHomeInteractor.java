package ponto.application.usecase.timesheet;

import ponto.application.port.in.timesheet.GetHomeQuery;
import ponto.application.port.out.DatabaseInfoPort;
import ponto.application.port.out.ReadCachePort;
import ponto.application.port.out.TimesheetRepository;
import ponto.application.port.out.TransactionPort;
import ponto.domain.model.common.CacheDomain;
import ponto.domain.model.common.Dur;
import ponto.domain.model.common.Str;
import ponto.domain.model.common.Time;
import ponto.domain.model.company.Company;
import ponto.domain.model.timesheet.BankPeriod;
import ponto.domain.model.timesheet.BankSummary;
import ponto.domain.model.timesheet.DayFlags;
import ponto.domain.model.timesheet.Entry;
import ponto.domain.model.timesheet.Holidays;
import ponto.domain.model.timesheet.HomeView;
import ponto.domain.model.timesheet.TimesheetRules;
import ponto.domain.model.timesheet.TimesheetStats;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Supplier;

public final class GetHomeInteractor implements GetHomeQuery {
    private final TransactionPort tx;
    private final TimesheetRepository repo;
    private final DatabaseInfoPort dbInfo;
    private final ReadCachePort cache;
    private final Holidays calendar;
    private final Supplier<Company> activeCompany;
    private final Supplier<String> who;

    public GetHomeInteractor(TransactionPort tx, TimesheetRepository repo, DatabaseInfoPort dbInfo,
                             ReadCachePort cache, Holidays calendar,
                             Supplier<Company> activeCompany, Supplier<String> who) {
        this.tx = tx;
        this.repo = repo;
        this.dbInfo = dbInfo;
        this.cache = cache;
        this.calendar = calendar;
        this.activeCompany = activeCompany;
        this.who = who;
    }

    @Override
    public HomeView execute() {
        return cache.get(dbInfo.companyId(), CacheDomain.TIMESHEET, "home:" + Time.today(), () ->
                tx.execute(() -> {
                    LocalDate today = Time.today();
                    LocalDate from = today.withDayOfMonth(1);
                    Company c = activeCompany.get();
                    BankPeriod period = BankPeriod.parse(c.bankPeriod());
                    LocalDate first = period == BankPeriod.CONTINUOUS ? repo.min() : null;
                    LocalDate bankFrom, bankTo;
                    if (period == BankPeriod.CONTINUOUS) {
                        bankFrom = first == null ? today : first;
                        bankTo = today;
                    } else {
                        YearMonth ym = YearMonth.from(today);
                        bankFrom = period.blockStart(ym).atDay(1);
                        bankTo = period.blockEnd(ym).atEndOfMonth();
                    }
                    LocalDate bankEnd = bankTo.isAfter(today) ? today : bankTo;
                    List<Entry> bankRows = bankFrom.isAfter(bankEnd) ? List.of() : repo.between(bankFrom, bankEnd);
                    long mins = 0;
                    for (Entry e : bankRows) if (e.min() > 0 && !e.dia().isBefore(from)) mins += e.min();
                    List<Entry> half = repo.openAll().stream().filter(Entry::open).toList();
                    String since = "";
                    if (!half.isEmpty() && half.getFirst().dia().isBefore(from))
                        since = Str.d(half.getFirst().dia());
                    TimesheetStats st = repo.stats();
                    int daily = TimesheetRules.dailyMinutes(c);
                    int tol = TimesheetRules.toleranceMinutes(c);
                    DayFlags flags = repo.allFlags();
                    Set<LocalDate> fl = new HashSet<>(flags.faltas());
                    Set<LocalDate> nm = new HashSet<>(flags.normais());
                    Set<LocalDate> extraOff = calendar.extraDays();
                    BankSummary b = TimesheetCalculations.computeBank(period, YearMonth.from(today), first, today,
                            daily, tol, TimesheetCalculations.dayMins(bankRows), fl, nm, calendar, extraOff);
                    return new HomeView(
                            who.get(), c.name(), c.id(), st.count(),
                            mins, Dur.hm(mins), Str.n(mins / 60.0),
                            b.saldoLabel(), b.saldoMins(), b.planLabel(), b.neg(),
                            half.size(), since, TimesheetRules.maskDbUrl(dbInfo.url()),
                            st.min() == null ? "" : Str.iso(st.min()),
                            st.max() == null ? "" : Str.iso(st.max()),
                            Str.d(st.min()), Str.d(st.max()),
                            period.wire(), period.label(), b.blockLabel(), Str.iso(b.from()), Str.iso(b.to()));
                }));
    }
}
