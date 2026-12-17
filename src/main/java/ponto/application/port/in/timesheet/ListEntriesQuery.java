package ponto.application.port.in.timesheet;

import ponto.domain.model.timesheet.EntriesPage;
import ponto.domain.model.timesheet.Entry;
import ponto.domain.model.timesheet.EntryTotals;
import ponto.domain.model.timesheet.FilteredRange;
import java.time.LocalDate;
import java.util.List;

public interface ListEntriesQuery {
    Entry byId(int id);
    List<Entry> on(LocalDate dia);
    int count();
    LocalDate min();
    LocalDate max();
    int countOn(LocalDate dia);
    List<Entry> recent(int n, int skip);
    List<Entry> search(String q);
    List<Entry> byDay(String pattern, int n, int skip);
    int countDay(String pattern);
    List<Entry> list(String q, String filter, int n, int skip);
    int count(String q, String filter);
    EntryTotals listTotals(String q, String filter);
    List<Entry> listBetween(LocalDate from, LocalDate to, int n, int skip);
    FilteredRange filteredRange(LocalDate from, LocalDate to, String query, int n, int skip);
    EntriesPage entriesRange(LocalDate from, LocalDate to, String query, int n, int skip);
    EntriesPage entriesList(String q, String filter, int n, int skip);
    int countBetween(LocalDate from, LocalDate to);
    EntryTotals totalsBetween(LocalDate from, LocalDate to);
    long overtimeBetween(LocalDate from, LocalDate to);
    long overtime(String q, String filter);
}
