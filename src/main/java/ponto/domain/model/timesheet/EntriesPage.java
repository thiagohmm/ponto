package ponto.domain.model.timesheet;

import java.time.LocalDate;
import java.util.List;

/** Paginated entries response with totals, overtime and day flags. */
public record EntriesPage(List<Entry> entries, EntryTotals totals, long total, long overtime,
                          List<LocalDate> faltas, List<LocalDate> normais) { }
