package ponto.tools.sql.adapter.out.export;

import ponto.tools.shared.adapter.in.web.JsonMap;
import ponto.tools.sql.adapter.out.jdbc.EditService;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

/**
 * Exports query results or table data to CloudBeaver-style formats:
 * CSV (custom delimiter/header), TSV, JSON, SQL INSERT, Markdown, HTML, XML.
 */
public final class ExportService {

    /** CSV with default comma delimiter and header. */
    public static String csv(List<String> labels, List<Map<String, Object>> rows) {
        return delimited(labels, rows, ",", true);
    }

    /** Delimited export (CSV/TSV) with configurable delimiter and optional header. */
    public static String delimited(List<String> labels, List<Map<String, Object>> rows,
                                   String delimiter, boolean includeHeader) {
        String delim = (delimiter == null || delimiter.isEmpty()) ? "," : delimiter;
        StringBuilder out = new StringBuilder();
        if (includeHeader) {
            out.append(String.join(delim, labels.stream().map(s -> csvField(s, delim)).toList())).append('\n');
        }
        for (Map<String, Object> row : rows) {
            StringBuilder line = new StringBuilder();
            for (int i = 0; i < labels.size(); i++) {
                if (i > 0) line.append(delim);
                Object v = row.get(labels.get(i));
                line.append(csvField(v == null ? "" : String.valueOf(v), delim));
            }
            out.append(line).append('\n');
        }
        return out.toString();
    }

    public static String tsv(List<String> labels, List<Map<String, Object>> rows, boolean includeHeader) {
        return delimited(labels, rows, "\t", includeHeader);
    }

    private static String csvField(String s, String delim) {
        if (s == null) s = "";
        boolean needsQuotes = s.contains(delim) || s.contains("\"") || s.contains("\n") || s.contains("\r");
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

    /** Generates SQL INSERT statements for each row. */
    public static String sqlInsert(List<String> labels, List<Map<String, Object>> rows,
                                   String dbType, String schema, String table) {
        String target = (table == null || table.isBlank())
                ? EditService.quoteIdent(dbType, "resultado")
                : EditService.schemaPrefix(dbType, schema, table);
        String cols = String.join(", ", labels.stream().map(c -> EditService.quoteIdent(dbType, c)).toList());
        StringBuilder out = new StringBuilder();
        for (Map<String, Object> row : rows) {
            out.append("INSERT INTO ").append(target).append(" (").append(cols).append(") VALUES (");
            for (int i = 0; i < labels.size(); i++) {
                if (i > 0) out.append(", ");
                out.append(EditService.sqlLiteral(row.get(labels.get(i))));
            }
            out.append(");\n");
        }
        return out.toString();
    }

    /** Generates a GitHub-Flavored Markdown table. */
    public static String markdown(List<String> labels, List<Map<String, Object>> rows) {
        StringBuilder out = new StringBuilder();
        out.append("| ").append(String.join(" | ", labels.stream().map(ExportService::mdEscape).toList())).append(" |\n");
        out.append("| ").append(String.join(" | ", labels.stream().map(l -> "---").toList())).append(" |\n");
        for (Map<String, Object> row : rows) {
            out.append("| ");
            for (int i = 0; i < labels.size(); i++) {
                if (i > 0) out.append(" | ");
                Object v = row.get(labels.get(i));
                out.append(v == null ? "*NULL*" : mdEscape(String.valueOf(v)));
            }
            out.append(" |\n");
        }
        return out.toString();
    }

    private static String mdEscape(String s) {
        return s.replace("|", "\\|").replace("\r\n", " ").replace("\n", " ").replace("\r", " ");
    }

    /** Generates a clean standalone HTML table. */
    public static String html(List<String> labels, List<Map<String, Object>> rows, String title) {
        StringBuilder out = new StringBuilder();
        out.append("<!DOCTYPE html><html><head><meta charset=\"utf-8\"><title>")
                .append(xmlEscape(title == null || title.isBlank() ? "Exportação Ponto SQL" : title))
                .append("</title><style>body{font-family:sans-serif;padding:16px}table{border-collapse:collapse;width:100%;font-size:13px}th,td{border:1px solid #d1d5db;padding:6px 10px;text-align:left}th{background:#f3f4f6}tr:nth-child(even){background:#f9fafb}.null{color:#9ca3af;font-style:italic}</style></head><body><table><thead><tr>");
        for (String l : labels) out.append("<th>").append(xmlEscape(l)).append("</th>");
        out.append("</tr></thead><tbody>");
        for (Map<String, Object> row : rows) {
            out.append("<tr>");
            for (String l : labels) {
                Object v = row.get(l);
                if (v == null) out.append("<td class=\"null\">NULL</td>");
                else out.append("<td>").append(xmlEscape(String.valueOf(v))).append("</td>");
            }
            out.append("</tr>");
        }
        out.append("</tbody></table></body></html>");
        return out.toString();
    }

    /** Generates an XML document with <rows><row><col>...</col></row></rows>. */
    public static String xml(List<String> labels, List<Map<String, Object>> rows) {
        StringBuilder out = new StringBuilder();
        out.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<rows>\n");
        for (Map<String, Object> row : rows) {
            out.append("  <row>\n");
            for (String l : labels) {
                String tag = xmlTag(l);
                Object v = row.get(l);
                if (v == null) {
                    out.append("    <").append(tag).append(" nil=\"true\"/>\n");
                } else {
                    out.append("    <").append(tag).append(">")
                            .append(xmlEscape(String.valueOf(v)))
                            .append("</").append(tag).append(">\n");
                }
            }
            out.append("  </row>\n");
        }
        out.append("</rows>\n");
        return out.toString();
    }

    private static String xmlTag(String name) {
        if (name == null || name.isBlank()) return "col";
        String clean = name.replaceAll("[^A-Za-z0-9_.-]", "_");
        if (!Character.isLetter(clean.charAt(0)) && clean.charAt(0) != '_') clean = "c_" + clean;
        return clean;
    }

    private static String xmlEscape(String s) {
        return s.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;")
                .replace("'", "&apos;");
    }

    public static byte[] csvBytes(List<String> labels, List<Map<String, Object>> rows) {
        return csv(labels, rows).getBytes(StandardCharsets.UTF_8);
    }
}
