package ponto.domain.model.timesheet;

import java.util.List;

/** Paginated and text-filtered entry range with totals and overtime. */
public record FilteredRange(List<Entry> entries, EntryTotals totals, long total, long overtime) { }
