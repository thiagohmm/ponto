package ponto.application.port.in.files;

public interface DownloadAttachmentQuery {
    byte[] downloadNoteFile(int id);
    byte[] downloadCardFile(int id);
}
