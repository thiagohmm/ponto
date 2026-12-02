package ponto.domain.model;

import java.time.LocalDate;

/** Aggregate statistics of timesheet entries for the active company. */
public record TimesheetStats(int count, LocalDate min, LocalDate max) { }
