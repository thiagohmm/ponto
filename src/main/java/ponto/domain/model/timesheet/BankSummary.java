package ponto.domain.model.timesheet;

import java.time.YearMonth;

/** Monthly hours bank summary. */
public record BankSummary(YearMonth ym, long saldoMins, String saldoLabel, int dailyMins,
                          int remaining, int planMins, String planLabel, boolean neg) { }
