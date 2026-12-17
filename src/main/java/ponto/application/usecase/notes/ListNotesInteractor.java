package ponto.application.usecase.notes;

import ponto.application.port.in.notes.ListNotesQuery;
import ponto.application.port.out.NotesRepository;
import ponto.application.port.out.ReadCachePort;
import ponto.domain.model.common.CacheDomain;
import ponto.domain.model.notes.Note;

import java.util.List;
import java.util.function.IntSupplier;

public final class ListNotesInteractor implements ListNotesQuery {
    private final NotesRepository repo;
    private final ReadCachePort cache;
    private final IntSupplier companyId;

    public ListNotesInteractor(NotesRepository repo, ReadCachePort cache, IntSupplier companyId) {
        this.repo = repo;
        this.cache = cache;
        this.companyId = companyId;
    }

    @Override
    public List<Note> execute(String q) {
        if (q == null || q.isBlank()) {
            return cache.get(companyId.getAsInt(), CacheDomain.NOTES, "list", () -> List.copyOf(repo.list(null)));
        }
        return repo.list(q);
    }
}
