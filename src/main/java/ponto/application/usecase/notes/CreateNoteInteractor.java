package ponto.application.usecase.notes;

import ponto.application.port.in.notes.CreateNoteUseCase;
import ponto.application.port.out.NotesRepository;
import ponto.application.port.out.ReadCachePort;
import ponto.domain.model.common.CacheDomain;
import ponto.domain.model.notes.Note;

import java.util.List;
import java.util.function.IntSupplier;

public final class CreateNoteInteractor implements CreateNoteUseCase {
    private final NotesRepository repo;
    private final ReadCachePort cache;
    private final IntSupplier companyId;

    public CreateNoteInteractor(NotesRepository repo, ReadCachePort cache, IntSupplier companyId) {
        this.repo = repo;
        this.cache = cache;
        this.companyId = companyId;
    }

    @Override
    public Note execute(String title, String body) {
        Note n = repo.create(title, body);
        cache.invalidate(companyId.getAsInt(), CacheDomain.NOTES, CacheDomain.DIARIO);
        return n;
    }

    @Override
    public Note execute(String title, String body, Integer folderId, List<Integer> tagIds) {
        Note n = repo.create(title, body, folderId, tagIds);
        cache.invalidate(companyId.getAsInt(), CacheDomain.NOTES, CacheDomain.DIARIO);
        try { repo.refreshEmbedding(n); } catch (RuntimeException ignored) { }
        return n;
    }
}
