package ponto.application.usecase.notes;

import ponto.application.port.in.notes.RestoreNoteRevisionUseCase;
import ponto.application.port.out.NotesRepository;
import ponto.application.port.out.ReadCachePort;
import ponto.domain.model.common.CacheDomain;
import ponto.domain.model.notes.Note;

import java.util.function.IntSupplier;

public final class RestoreNoteRevisionInteractor implements RestoreNoteRevisionUseCase {
    private final NotesRepository repo;
    private final ReadCachePort cache;
    private final IntSupplier companyId;

    public RestoreNoteRevisionInteractor(NotesRepository repo, ReadCachePort cache, IntSupplier companyId) {
        this.repo = repo;
        this.cache = cache;
        this.companyId = companyId;
    }

    @Override
    public Note execute(int id, int revId, int revision) {
        Note n = repo.restoreRevision(id, revId, revision);
        cache.invalidate(companyId.getAsInt(), CacheDomain.NOTES, CacheDomain.DIARIO);
        try { repo.refreshEmbedding(n); } catch (RuntimeException ignored) { }
        return n;
    }
}
