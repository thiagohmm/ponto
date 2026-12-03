package ponto.domain.model;

/** Logical cache partitions invalidated by write use cases. */
public enum CacheDomain {
    TIMESHEET,
    NOTES,
    KANBAN,
    DIARIO,
    TICKETS,
    COMPANY
}
