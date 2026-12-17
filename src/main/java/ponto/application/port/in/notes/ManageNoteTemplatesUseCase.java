package ponto.application.port.in.notes;

import ponto.domain.model.notes.NoteTemplate;

public interface ManageNoteTemplatesUseCase {
    NoteTemplate create(String name, String body);
    NoteTemplate update(int id, String name, String body);
    void delete(int id);
}
