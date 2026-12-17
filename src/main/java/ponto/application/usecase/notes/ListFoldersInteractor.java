package ponto.application.usecase.notes;

import ponto.application.port.in.notes.ListFoldersQuery;
import ponto.application.port.out.NotesRepository;
import ponto.application.port.out.ReadCachePort;
import ponto.domain.model.common.CacheDomain;
import ponto.domain.model.notes.Folder;
import java.util.List;
import java.util.function.IntSupplier;

public final class ListFoldersInteractor implements ListFoldersQuery {
    private final NotesRepository repo;
    private final ReadCachePort cache;
    private final IntSupplier companyId;

    public ListFoldersInteractor(NotesRepository repo, ReadCachePort cache, IntSupplier companyId) {
        this.repo = repo;
        this.cache = cache;
        this.companyId = companyId;
    }

    @Override
    public List<Folder> execute() {
        return cache.get(companyId.getAsInt(), CacheDomain.NOTES, "folders", () -> List.copyOf(repo.folders()));
    }
}
