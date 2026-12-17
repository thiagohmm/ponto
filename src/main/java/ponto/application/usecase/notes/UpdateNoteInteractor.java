package ponto.application.usecase.notes;

import ponto.application.port.in.notes.UpdateNoteUseCase;
import ponto.application.port.out.NotesRepository;
import ponto.application.port.out.ReadCachePort;
import ponto.domain.model.common.CacheDomain;
import ponto.domain.model.notes.Note;

import java.util.function.IntSupplier;

public final class UpdateNoteInteractor implements UpdateNoteUseCase {
    private final NotesRepository repo;
    private final ReadCachePort cache;
    private final IntSupplier companyId;

    public UpdateNoteInteractor(NotesRepository repo, ReadCachePort cache, IntSupplier companyId) {
        this.repo = repo;
        this.cache = cache;
        this.companyId = companyId;
    }

    @Override
    public Note execute(int id, String title, String body, int revision) {
        Note n = repo.update(id, title, body, revision);
        cache.invalidate(companyId.getAsInt(), CacheDomain.NOTES, CacheDomain.DIARIO, CacheDomain.TICKETS);
        try { repo.refreshEmbedding(n); } catch (RuntimeException ignored) { }
        return n;
    }
}
