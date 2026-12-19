package ponto.application.port.out;

import ponto.domain.model.alerts.SyncFailure;
import ponto.domain.model.kanban.KanbanCardFile;
import ponto.domain.model.notes.NoteFile;

import java.util.Collection;
import java.util.List;
import java.util.Map;

/** Outbound port for note and kanban card attachments and async object-store sync. */
public interface AttachmentRepository extends AutoCloseable {
    void start();
    @Override void close();
    void retry();
    boolean configured();
    boolean storageUp();
    int pending();
    long maxUploadBytes();
    long maxDocUploadBytes();

    /** Files of one company whose object-store sync is not settled. */
    List<SyncFailure> syncFailures(int companyId);

    Map<Integer, List<String>> namesByNotes(int companyId, Collection<Integer> noteIds);
    List<NoteFile> listNoteFiles(int companyId, int noteId);
    Map<Integer, String> statesForNote(int companyId, int noteId);
    NoteFile addNoteFile(int companyId, int noteId, String name, String contentType, byte[] data);
    NoteFile mustNoteFile(int companyId, int id);
    byte[] downloadNoteFile(int companyId, int id);
    void removeNoteFile(int companyId, int id);
    String noteFileState(int companyId, int id);

    List<KanbanCardFile> listCardFiles(int companyId, int cardId);
    Map<Integer, String> statesForCard(int companyId, int cardId);
    KanbanCardFile addCardFile(int companyId, int cardId, String name, String contentType, byte[] data);
    KanbanCardFile mustCardFile(int companyId, int id);
    byte[] downloadCardFile(int companyId, int id);
    void removeCardFile(int companyId, int id);
    String cardFileState(int companyId, int id);

    void scheduleNoteDeletion(int companyId, int noteId);
    void scheduleCardDeletion(int companyId, int cardId);
    void kick();
}
