package ponto.tools.sql.application.usecase;

import ponto.tools.sql.application.port.in.ExportQueryResultUseCase;
import ponto.tools.sql.application.port.out.ResultExportPort;

import java.io.IOException;
import java.util.List;
import java.util.Map;

public final class ExportQueryResultInteractor implements ExportQueryResultUseCase {
    private final ResultExportPort exporter;
    public ExportQueryResultInteractor(ResultExportPort exporter) { this.exporter = exporter; }
    @Override public String execute(String format, List<String> labels, List<Map<String, Object>> rows,
                                    String delimiter, boolean includeHeader, String dbType, String schema, String table) throws IOException {
        return exporter.exportText(format, labels, rows, delimiter, includeHeader, dbType, schema, table);
    }
}
