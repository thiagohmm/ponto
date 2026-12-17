package ponto.domain.model.timesheet;

import ponto.domain.model.common.Dur;

/** Worked duration and open-entry count across a list of entries. */
public record EntryTotals(long mins, int open) {
    public String dur() { return Dur.hm(mins); }
    public String hours() { return Dur.dec(mins); }
}
