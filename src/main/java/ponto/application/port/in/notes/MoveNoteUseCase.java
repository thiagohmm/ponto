package ponto.application.port.in.notes;

import ponto.domain.model.Note;

public interface MoveNoteUseCase {
    Note execute(int id, Integer folderId);
}
