package ponto.application.usecase.files;

import ponto.application.port.in.files.ListAttachmentsQuery;
import ponto.application.port.out.AttachmentRepository;
import ponto.domain.model.kanban.KanbanCardFile;
import ponto.domain.model.notes.NoteFile;
import java.util.List;
import java.util.Map;
import java.util.function.IntSupplier;

public final class ListAttachmentsInteractor implements ListAttachmentsQuery {
    private final AttachmentRepository repo;
    private final IntSupplier companyId;

    public ListAttachmentsInteractor(AttachmentRepository repo, IntSupplier companyId) {
        this.repo = repo;
        this.companyId = companyId;
    }

    @Override public Map<Integer, List<String>> noteFileNames(List<Integer> noteIds) { return repo.namesByNotes(companyId.getAsInt(), noteIds); }
    @Override public List<NoteFile> listNoteFiles(int noteId) { return repo.listNoteFiles(companyId.getAsInt(), noteId); }
    @Override public Map<Integer, String> noteFileStates(int noteId) { return repo.statesForNote(companyId.getAsInt(), noteId); }
    @Override public NoteFile mustNoteFile(int id) { return repo.mustNoteFile(companyId.getAsInt(), id); }
    @Override public String noteFileState(int id) { return repo.noteFileState(companyId.getAsInt(), id); }
    @Override public List<KanbanCardFile> listCardFiles(int cardId) { return repo.listCardFiles(companyId.getAsInt(), cardId); }
    @Override public Map<Integer, String> cardFileStates(int cardId) { return repo.statesForCard(companyId.getAsInt(), cardId); }
    @Override public KanbanCardFile mustCardFile(int id) { return repo.mustCardFile(companyId.getAsInt(), id); }
    @Override public String cardFileState(int id) { return repo.cardFileState(companyId.getAsInt(), id); }
}
