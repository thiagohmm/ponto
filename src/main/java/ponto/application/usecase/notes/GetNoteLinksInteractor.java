package ponto.application.usecase.notes;

import ponto.application.port.in.notes.GetNoteLinksQuery;
import ponto.application.port.out.NotesRepository;
import java.util.List;
import java.util.Map;

public final class GetNoteLinksInteractor implements GetNoteLinksQuery {
    private final NotesRepository repo;
    public GetNoteLinksInteractor(NotesRepository repo) { this.repo = repo; }
    @Override public List<Map<String, Object>> linksOut(int noteId) { return repo.linksOut(noteId); }
    @Override public List<Map<String, Object>> linksIn(int noteId) { return repo.linksIn(noteId); }
}
