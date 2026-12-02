package ponto.application.port.in.files;

import ponto.domain.model.KanbanCardFile;
import ponto.domain.model.NoteFile;

public interface UploadAttachmentUseCase {
    NoteFile addNoteFile(int noteId, String name, String contentType, byte[] data);
    KanbanCardFile addCardFile(int cardId, String name, String contentType, byte[] data);
}
