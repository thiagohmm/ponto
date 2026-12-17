package ponto.application.port.in.notes;

import ponto.domain.model.notes.Note;

public interface RestoreNoteRevisionUseCase {
    Note execute(int id, int revId, int revision);
}
