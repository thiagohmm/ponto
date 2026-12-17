package ponto.domain.model.timesheet;

import java.time.LocalDate;

/** Single day entry in the hours bank breakdown. */
public record BankDay(LocalDate dia, long mins, boolean falta, boolean normal,
                      DayClassification classification) {
    /** Wire name of the day kind, kept stable for the HTTP/UI contract. */
    public String kind() { return classification.wire(); }
}
