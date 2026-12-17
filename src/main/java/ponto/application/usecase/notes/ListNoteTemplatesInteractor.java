package ponto.application.usecase.notes;

import ponto.application.port.in.notes.ListNoteTemplatesQuery;
import ponto.application.port.out.NotesRepository;
import ponto.application.port.out.ReadCachePort;
import ponto.domain.model.common.CacheDomain;
import ponto.domain.model.notes.NoteTemplate;
import java.util.List;
import java.util.function.IntSupplier;

public final class ListNoteTemplatesInteractor implements ListNoteTemplatesQuery {
    private final NotesRepository repo;
    private final ReadCachePort cache;
    private final IntSupplier companyId;

    public ListNoteTemplatesInteractor(NotesRepository repo, ReadCachePort cache, IntSupplier companyId) {
        this.repo = repo;
        this.cache = cache;
        this.companyId = companyId;
    }

    @Override
    public List<NoteTemplate> execute() {
        return cache.get(companyId.getAsInt(), CacheDomain.NOTES, "templates", () -> List.copyOf(repo.templates()));
    }
}
