package ponto.application.usecase.timesheet;

import ponto.application.port.in.timesheet.ListEntriesQuery;
import ponto.application.port.out.ReadCachePort;
import ponto.application.port.out.TimesheetRepository;
import ponto.application.port.out.TransactionPort;
import ponto.domain.model.common.CacheDomain;
import ponto.domain.model.common.Parse;
import ponto.domain.model.common.Time;
import ponto.domain.model.company.Company;
import ponto.domain.model.timesheet.BankRules;
import ponto.domain.model.timesheet.DayFlags;
import ponto.domain.model.timesheet.EntriesPage;
import ponto.domain.model.timesheet.Entry;
import ponto.domain.model.timesheet.EntryTotals;
import ponto.domain.model.timesheet.FilteredRange;
import ponto.domain.model.timesheet.Holidays;
import ponto.domain.model.timesheet.TimesheetRules;

import java.time.LocalDate;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.IntSupplier;
import java.util.function.Supplier;

public final class ListEntriesInteractor implements ListEntriesQuery {
    private final TransactionPort tx;
    private final TimesheetRepository repo;
    private final ReadCachePort cache;
    private final IntSupplier companyId;
    private final Holidays calendar;
    private final Supplier<Company> activeCompany;

    public ListEntriesInteractor(TransactionPort tx, TimesheetRepository repo, ReadCachePort cache,
                                 IntSupplier companyId, Holidays calendar, Supplier<Company> activeCompany) {
        this.tx = tx;
        this.repo = repo;
        this.cache = cache;
        this.companyId = companyId;
        this.calendar = calendar;
        this.activeCompany = activeCompany;
    }

    private List<Entry> rows(String q, String filter) {
        if (q != null && !q.isBlank()) {
            var matches = repo.search(q);
            if (filter == null || filter.isBlank()) return matches;
            String pattern = Parse.like(filter).pattern();
            return matches.stream().filter(e -> TimesheetCalculations.like(pattern, e.dia())).toList();
        }
        if (filter != null && !filter.isBlank()) return repo.byDay(Parse.like(filter).pattern());
        return repo.all();
    }

    private int dailyMinutes() { return TimesheetRules.dailyMinutes(activeCompany.get()); }
    private int toleranceMinutes() { return TimesheetRules.toleranceMinutes(activeCompany.get()); }

    @Override public Entry byId(int id) { return tx.execute(() -> repo.byId(id)); }
    @Override public List<Entry> on(LocalDate dia) { return tx.execute(() -> repo.on(dia)); }
    @Override public int count() { return tx.execute(repo::count); }
    @Override public LocalDate min() { return tx.execute(repo::min); }
    @Override public LocalDate max() { return tx.execute(repo::max); }
    @Override public int countOn(LocalDate dia) { return tx.execute(() -> repo.countOn(dia)); }
    @Override public List<Entry> recent(int n, int skip) { return tx.execute(() -> repo.recent(n, skip)); }
    @Override public List<Entry> search(String q) { return tx.execute(() -> repo.search(q)); }
    @Override public List<Entry> byDay(String pattern, int n, int skip) { return tx.execute(() -> repo.byDay(pattern, n, skip)); }
    @Override public int countDay(String pattern) { return tx.execute(() -> repo.countDay(pattern)); }

    @Override
    public List<Entry> list(String q, String filter, int n, int skip) {
        return tx.execute(() -> {
            if (q != null && !q.isBlank()) return rows(q, filter);
            if (filter != null && !filter.isBlank()) {
                Parse.Like f = Parse.like(filter);
                return repo.byDay(f.pattern(), n, skip);
            }
            return repo.recent(n, skip);
        });
    }

    @Override
    public int count(String q, String filter) {
        return tx.execute(() -> {
            if (q != null && !q.isBlank()) return rows(q, filter).size();
            if (filter != null && !filter.isBlank()) return repo.countDay(Parse.like(filter).pattern());
            return repo.count();
        });
    }

    @Override
    public EntryTotals listTotals(String q, String filter) {
        return tx.execute(() -> TimesheetCalculations.computeTotals(rows(q, filter)));
    }

    @Override
    public List<Entry> listBetween(LocalDate from, LocalDate to, int n, int skip) {
        return tx.execute(() -> repo.between(from, to, n, skip));
    }

    @Override
    public FilteredRange filteredRange(LocalDate from, LocalDate to, String query, int n, int skip) {
        return tx.execute(() -> {
            var matches = repo.search(query).stream()
                    .filter(e -> !e.dia().isBefore(from) && !e.dia().isAfter(to)).toList();
            EntryTotals tot = TimesheetCalculations.computeTotals(matches);
            DayFlags flags = repo.allFlags();
            Set<LocalDate> fl = new HashSet<>(flags.faltas());
            Set<LocalDate> nm = new HashSet<>(flags.normais());
            Set<LocalDate> extraOff = calendar.extraDays();
            long daily = dailyMinutes();
            int tol = toleranceMinutes();
            LocalDate today = Time.today();
            long overtime = 0;
            for (var day : TimesheetCalculations.dayMins(matches).entrySet()) {
                if (!day.getKey().isAfter(today))
                    overtime += BankRules.day(day.getValue(), daily, tol, fl.contains(day.getKey()),
                            nm.contains(day.getKey()), !calendar.off(day.getKey(), extraOff).isEmpty(), true);
            }
            return new FilteredRange(TimesheetCalculations.slice(matches, n, skip), tot, matches.size(), overtime);
        });
    }

    @Override
    public EntriesPage entriesRange(LocalDate from, LocalDate to, String query, int n, int skip) {
        String key = "er:" + Time.today() + ":" + from + ":" + to + ":" + (query == null ? "" : query) + ":" + n + ":" + skip;
        return cache.get(companyId.getAsInt(), CacheDomain.TIMESHEET, key, () -> tx.execute(() -> {
            DayFlags flags = repo.allFlags();
            Set<LocalDate> fl = new HashSet<>(flags.faltas());
            Set<LocalDate> nm = new HashSet<>(flags.normais());
            Set<LocalDate> extraOff = calendar.extraDays();
            long daily = dailyMinutes();
            int tol = toleranceMinutes();
            LocalDate today = Time.today();
            if (query != null && !query.isBlank()) {
                var matches = repo.search(query).stream()
                        .filter(e -> !e.dia().isBefore(from) && !e.dia().isAfter(to)).toList();
                EntryTotals tot = TimesheetCalculations.computeTotals(matches);
                long overtime = 0;
                for (var day : TimesheetCalculations.dayMins(matches).entrySet()) {
                    if (!day.getKey().isAfter(today))
                        overtime += BankRules.day(day.getValue(), daily, tol, fl.contains(day.getKey()),
                                nm.contains(day.getKey()), !calendar.off(day.getKey(), extraOff).isEmpty(), true);
                }
                return new EntriesPage(TimesheetCalculations.slice(matches, n, skip), tot, matches.size(), overtime, flags.faltas(), flags.normais());
            }
            List<Entry> all = repo.between(from, to);
            EntryTotals tot = TimesheetCalculations.computeTotals(all);
            long overtime = TimesheetCalculations.computeSaldoBetween(from, to, today, daily, tol,
                    TimesheetCalculations.dayMins(all), fl, nm, calendar, extraOff);
            return new EntriesPage(TimesheetCalculations.slice(all, n, skip), tot, all.size(), overtime, flags.faltas(), flags.normais());
        }));
    }

    @Override
    public EntriesPage entriesList(String q, String filter, int n, int skip) {
        String key = "el:" + Time.today() + ":" + (q == null ? "" : q) + ":" + (filter == null ? "" : filter) + ":" + n + ":" + skip;
        return cache.get(companyId.getAsInt(), CacheDomain.TIMESHEET, key, () -> tx.execute(() -> {
            DayFlags flags = repo.allFlags();
            Set<LocalDate> fl = new HashSet<>(flags.faltas());
            Set<LocalDate> nm = new HashSet<>(flags.normais());
            Set<LocalDate> extraOff = calendar.extraDays();
            long daily = dailyMinutes();
            int tol = toleranceMinutes();
            LocalDate today = Time.today();
            List<Entry> all = rows(q, filter);
            EntryTotals tot = TimesheetCalculations.computeTotals(all);
            long ot = TimesheetCalculations.computeOvertime(q, filter, all, today, daily, tol, fl, nm, calendar, extraOff);
            List<Entry> page = (q != null && !q.isBlank()) ? all : TimesheetCalculations.slice(all, n, skip);
            return new EntriesPage(page, tot, all.size(), ot, flags.faltas(), flags.normais());
        }));
    }

    @Override public int countBetween(LocalDate from, LocalDate to) { return tx.execute(() -> repo.countBetween(from, to)); }
    @Override public EntryTotals totalsBetween(LocalDate from, LocalDate to) { return tx.execute(() -> TimesheetCalculations.computeTotals(repo.between(from, to))); }

    @Override
    public long overtimeBetween(LocalDate from, LocalDate to) {
        return tx.execute(() -> {
            LocalDate today = Time.today();
            LocalDate end = to.isAfter(today) ? today : to;
            if (from.isAfter(end)) return 0L;
            DayFlags flags = repo.allFlags();
            return TimesheetCalculations.computeSaldoBetween(from, to, today, dailyMinutes(), toleranceMinutes(),
                    TimesheetCalculations.dayMins(repo.between(from, end)),
                    new HashSet<>(flags.faltas()), new HashSet<>(flags.normais()), calendar, calendar.extraDays());
        });
    }

    @Override
    public long overtime(String q, String filter) {
        return tx.execute(() -> {
            DayFlags flags = repo.allFlags();
            return TimesheetCalculations.computeOvertime(q, filter, rows(q, filter), Time.today(), dailyMinutes(), toleranceMinutes(),
                    new HashSet<>(flags.faltas()), new HashSet<>(flags.normais()), calendar, calendar.extraDays());
        });
    }
}
