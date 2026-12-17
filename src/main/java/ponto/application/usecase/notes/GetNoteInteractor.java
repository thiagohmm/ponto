package ponto.application.usecase.notes;

import ponto.application.port.in.notes.GetNoteQuery;
import ponto.application.port.out.NotesRepository;
import ponto.domain.model.notes.Note;

public final class GetNoteInteractor implements GetNoteQuery {
    private final NotesRepository repo;
    public GetNoteInteractor(NotesRepository repo) { this.repo = repo; }
    @Override public Note byId(int id) { return repo.byId(id); }
}
