package ponto.domain.model;

import java.util.List;

/** Coherent monthly hours bank snapshot (summary + daily breakdown + history). */
public record BankSnapshot(BankSummary bank, List<BankDay> days, List<MonthSaldo> months) { }
