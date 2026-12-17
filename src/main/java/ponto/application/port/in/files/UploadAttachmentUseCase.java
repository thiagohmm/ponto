package ponto.application.port.in.files;

import ponto.domain.model.kanban.KanbanCardFile;
import ponto.domain.model.notes.NoteFile;

public interface UploadAttachmentUseCase {
    NoteFile addNoteFile(int noteId, String name, String contentType, byte[] data);
    KanbanCardFile addCardFile(int cardId, String name, String contentType, byte[] data);
}
