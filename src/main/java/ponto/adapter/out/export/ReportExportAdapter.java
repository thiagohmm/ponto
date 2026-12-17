package ponto.adapter.out.export;

import ponto.application.port.out.ReportExporterPort;
import ponto.domain.exception.Problema;
import ponto.domain.model.timesheet.Report;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/** Driven adapter implementing ReportExporterPort via PDFBox, Apache POI and CSV. */
public final class ReportExportAdapter implements ReportExporterPort {
    @Override public byte[] toPdf(Report report) { return renderTemp("pdf", report); }
    @Override public byte[] toXls(Report report) { return renderTemp("xls", report); }
    @Override public byte[] toCsv(Report report) { return renderTemp("csv", report); }
    @Override public byte[] writePdf(Report report, Path target) { return Pdf.write(target, report); }
    @Override public byte[] writeXls(Report report, Path target) { return Xls.write(target, report); }
    @Override public byte[] writeCsv(Report report, Path target) { return Csv.write(target, report); }
    @Override public char csvSeparator() { return Csv.SEP; }

    private static byte[] renderTemp(String ext, Report r) {
        try {
            Path tmp = Files.createTempFile("ponto-", "." + ext);
            try {
                return switch (ext) {
                    case "pdf" -> Pdf.write(tmp, r);
                    case "xls" -> Xls.write(tmp, r);
                    case "csv" -> Csv.write(tmp, r);
                    default -> throw new Problema("exportar: " + ext);
                };
            } finally {
                Files.deleteIfExists(tmp);
            }
        } catch (IOException e) {
            throw new Problema("exportar: " + e.getMessage());
        }
    }
}
