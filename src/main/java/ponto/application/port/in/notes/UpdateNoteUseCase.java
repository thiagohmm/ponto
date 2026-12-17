package ponto.application.port.in.notes;

import ponto.domain.model.notes.Note;

public interface UpdateNoteUseCase {
    Note execute(int id, String title, String body, int revision);
}
