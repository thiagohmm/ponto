package ponto.application.port.in.notes;

import java.util.List;
import java.util.Map;

public interface GetNoteLinksQuery {
    List<Map<String, Object>> linksOut(int noteId);
    List<Map<String, Object>> linksIn(int noteId);
}
