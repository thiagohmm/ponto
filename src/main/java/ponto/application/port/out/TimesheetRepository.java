package ponto.application.port.out;

import ponto.domain.model.timesheet.DayFlags;
import ponto.domain.model.timesheet.Entry;
import ponto.domain.model.timesheet.TimesheetStats;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;

/** Outbound port for timesheet entries and day flags persistence. */
public interface TimesheetRepository {
    List<Entry> recent(int n, int skip);
    List<Entry> between(LocalDate a, LocalDate b);
    List<Entry> between(LocalDate a, LocalDate b, int n, int skip);
    int countBetween(LocalDate a, LocalDate b);
    List<Entry> on(LocalDate d);
    List<Entry> all();
    List<Entry> byDay(String like, int n, int skip);
    List<Entry> byDay(String like);
    int countDay(String like);
    List<Entry> search(String q);
    Entry byId(int id);
    List<Entry> openAll();
    int count();
    TimesheetStats stats();
    LocalDate min();
    LocalDate max();
    int insert(LocalDate dia, LocalTime tin, LocalTime tout, String just);
    void update(Entry e);
    void clearTimes(Entry e);
    void delete(int id);
    int deleteDay(LocalDate d);
    int countOn(LocalDate d);
    boolean flagOn(LocalDate d, String flag);
    void flagSet(LocalDate d, String flag);
    void flagClear(LocalDate d, String flag);
    List<LocalDate> flags(String flag, String like);
    DayFlags allFlags();
}
