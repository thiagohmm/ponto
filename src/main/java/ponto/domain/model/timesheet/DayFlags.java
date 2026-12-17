package ponto.domain.model.timesheet;

import java.time.LocalDate;
import java.util.List;

/** Per-company day-level flags (faltas and dias normais). */
public record DayFlags(List<LocalDate> faltas, List<LocalDate> normais) { }
