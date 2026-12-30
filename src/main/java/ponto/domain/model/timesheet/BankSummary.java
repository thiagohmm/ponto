package ponto.domain.model.timesheet;

import java.time.LocalDate;
import java.time.YearMonth;

/**
 * Hours bank summary for one accumulation period: saldo, jornada, days left
 * and the plan to zero the balance by the end of the period. {@code from}/{@code to}
 * delimit the period — the calendar block for fixed periods, the first record
 * until today for the continuous bank.
 */
public record BankSummary(YearMonth ym, long saldoMins, String saldoLabel, int dailyMins,
                          int toleranceMins, int remaining, int planMins, String planLabel, boolean neg,
                          BankPeriod period, String blockLabel, LocalDate from, LocalDate to) { }