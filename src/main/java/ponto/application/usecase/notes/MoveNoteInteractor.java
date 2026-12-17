package ponto.application.usecase.notes;

import ponto.application.port.in.notes.MoveNoteUseCase;
import ponto.application.port.out.NotesRepository;
import ponto.application.port.out.ReadCachePort;
import ponto.domain.model.common.CacheDomain;
import ponto.domain.model.notes.Note;

import java.util.function.IntSupplier;

public final class MoveNoteInteractor implements MoveNoteUseCase {
    private final NotesRepository repo;
    private final ReadCachePort cache;
    private final IntSupplier companyId;

    public MoveNoteInteractor(NotesRepository repo, ReadCachePort cache, IntSupplier companyId) {
        this.repo = repo;
        this.cache = cache;
        this.companyId = companyId;
    }

    @Override
    public Note execute(int id, Integer folderId) {
        Note n = repo.move(id, folderId);
        cache.invalidate(companyId.getAsInt(), CacheDomain.NOTES);
        return n;
    }
}
