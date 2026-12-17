package ponto.application.port.in.notes;

import ponto.domain.model.notes.Note;
import java.util.List;

public interface SearchNotesQuery {
    List<Note> execute(String q, String mode);
}
