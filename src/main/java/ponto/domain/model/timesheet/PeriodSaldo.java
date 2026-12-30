package ponto.domain.model.timesheet;

import java.time.LocalDate;
import java.time.YearMonth;

/**
 * Balance of one accumulation period of the hours bank (one calendar block
 * for fixed periods; the whole history for the continuous bank).
 */
public record PeriodSaldo(String key, String label, LocalDate from, LocalDate to,
                          YearMonth fromYm, YearMonth toYm, long saldoMins) { }