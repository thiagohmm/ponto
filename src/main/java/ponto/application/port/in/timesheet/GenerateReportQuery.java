package ponto.application.port.in.timesheet;

import ponto.domain.model.timesheet.Report;
import java.time.LocalDate;

public interface GenerateReportQuery {
    Report execute(LocalDate from, LocalDate to);
}
