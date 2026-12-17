package ponto.application.port.out;

import ponto.domain.model.timesheet.Report;

import java.nio.file.Path;

/** Outbound port for rendering timesheet reports into PDF, XLS and CSV formats. */
public interface ReportExporterPort {
    byte[] toPdf(Report report);
    byte[] toXls(Report report);
    byte[] toCsv(Report report);
    byte[] writePdf(Report report, Path target);
    byte[] writeXls(Report report, Path target);
    byte[] writeCsv(Report report, Path target);
    char csvSeparator();
}
