package ponto.application.usecase.notes;

import ponto.application.port.in.notes.ListTagsQuery;
import ponto.application.port.out.NotesRepository;
import ponto.application.port.out.ReadCachePort;
import ponto.domain.model.common.CacheDomain;
import ponto.domain.model.notes.Tag;
import java.util.List;
import java.util.function.IntSupplier;

public final class ListTagsInteractor implements ListTagsQuery {
    private final NotesRepository repo;
    private final ReadCachePort cache;
    private final IntSupplier companyId;

    public ListTagsInteractor(NotesRepository repo, ReadCachePort cache, IntSupplier companyId) {
        this.repo = repo;
        this.cache = cache;
        this.companyId = companyId;
    }

    @Override
    public List<Tag> execute() {
        return cache.get(companyId.getAsInt(), CacheDomain.NOTES, "tags", () -> List.copyOf(repo.tags()));
    }
}
