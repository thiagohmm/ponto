package ponto.application.port.in.files;

public interface DeleteAttachmentUseCase {
    void removeNoteFile(int id);
    void removeCardFile(int id);
}
