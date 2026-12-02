package ponto.tools.sql.application.port.out;

import java.io.IOException;
import java.util.List;
import java.util.Map;

public interface ResultExportPort {
    String exportText(String format, List<String> labels, List<Map<String, Object>> rows,
                      String delimiter, boolean includeHeader, String dbType, String schema, String table) throws IOException;
}
