package ponto.tools.sql.adapter.out.export;

import ponto.tools.sql.application.port.out.ResultExportPort;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

public final class ExportServiceAdapter implements ResultExportPort {
    @Override
    public String exportText(String format, List<String> labels, List<Map<String, Object>> rows,
                             String delimiter, boolean includeHeader, String dbType, String schema, String table) throws IOException {
        return switch (format) {
            case "csv" -> ExportService.delimited(labels, rows, delimiter, includeHeader);
            case "tsv" -> ExportService.tsv(labels, rows, includeHeader);
            case "json" -> new String(ExportService.json(labels, rows), StandardCharsets.UTF_8);
            case "sql" -> ExportService.sqlInsert(labels, rows, dbType, schema, table);
            case "markdown", "md" -> ExportService.markdown(labels, rows);
            case "html" -> ExportService.html(labels, rows, table);
            case "xml" -> ExportService.xml(labels, rows);
            default -> throw new IllegalArgumentException("Formato não suportado: " + format);
        };
    }
}
