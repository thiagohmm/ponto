package ponto.domain.model.timesheet;

import java.util.List;

/** Coherent hours bank snapshot (summary + daily breakdown + period history). */
public record BankSnapshot(BankSummary bank, List<BankDay> days, List<PeriodSaldo> periods) { }