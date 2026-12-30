package ponto.domain.model.company;

/**
 * One workplace: own punches, notes, day-off list, workday length and how the
 * hours bank accumulates ({@link ponto.domain.model.timesheet.BankPeriod}) and the
 * lateness tolerance in minutes (blank = 5, the default).
 */
public record Company(int id, String name, String off, String daily, String crea, String bankPeriod, String tolerance) { }