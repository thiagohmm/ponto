package ponto.application.port.in.notes;

import ponto.domain.model.notes.Note;

public interface MoveNoteUseCase {
    Note execute(int id, Integer folderId);
}
