package ponto.application.port.in.notes;

import ponto.domain.model.NoteTemplate;
import java.util.List;

public interface ListNoteTemplatesQuery {
    List<NoteTemplate> execute();
}
