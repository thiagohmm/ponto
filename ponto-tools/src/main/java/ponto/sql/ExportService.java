package ponto.sql;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

/** Exports query results to CSV or JSON. */
public final class ExportService {

    /** CSV: one header row, then one row per result row. */
    public static String csv(List<String> labels, List<Map<String, Object>> rows) {
        StringBuilder out = new StringBuilder();
        out.append(String.join(",", labels.stream().map(ExportService::csvField).toList())).append('\n');
        for (Map<String, Object> row : rows) {
            StringBuilder line = new StringBuilder();
            for (int i = 0; i < labels.size(); i++) {
                if (i > 0) line.append(',');
                Object v = row.get(labels.get(i));
                line.append(csvField(v == null ? "" : String.valueOf(v)));
            }
            out.append(line).append('\n');
        }
        return out.toString();
    }

    private static String csvField(String s) {
        if (s == null) s = "";
        boolean needsQuotes = s.contains(",") || s.contains("\"") || s.contains("\n") || s.contains("\r");
        if (!needsQuotes) return s;
        return "\"" + s.replace("\"", "\"\"") + "\"";
    }

    public static byte[] json(List<String> labels, List<Map<String, Object>> rows) throws IOException {
        var om = new tools.jackson.databind.json.JsonMapper();
        List<Map<String, Object>> outRows = new java.util.ArrayList<>();
        for (Map<String, Object> row : rows) {
            Map<String, Object> r = new java.util.LinkedHashMap<>();
            for (String l : labels) r.put(l, row.get(l));
            outRows.add(r);
        }
        Map<String, Object> payload = new java.util.LinkedHashMap<>();
        payload.put("columns", labels);
        payload.put("rows", outRows);
        payload.put("rowCount", outRows.size());
        return om.writerWithDefaultPrettyPrinter().writeValueAsBytes(payload);
    }

    public static byte[] csvBytes(List<String> labels, List<Map<String, Object>> rows) {
        return csv(labels, rows).getBytes(StandardCharsets.UTF_8);
    }
}
