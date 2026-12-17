package ponto.domain.model.timesheet;

import java.time.YearMonth;

/** Historical monthly balance point. */
public record MonthSaldo(YearMonth ym, long saldoMins) { }
