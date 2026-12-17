package ponto.application.usecase.notes;

import ponto.application.port.in.notes.ListNoteRevisionsQuery;
import ponto.application.port.out.NotesRepository;
import ponto.domain.model.notes.NoteRevision;
import java.util.List;

public final class ListNoteRevisionsInteractor implements ListNoteRevisionsQuery {
    private final NotesRepository repo;
    public ListNoteRevisionsInteractor(NotesRepository repo) { this.repo = repo; }
    @Override public List<NoteRevision> list(int noteId) { return repo.revisions(noteId); }
    @Override public NoteRevision byId(int noteId, int revId) { return repo.revision(noteId, revId); }
}
