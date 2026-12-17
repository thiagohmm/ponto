package ponto.application.usecase.notes;

import ponto.application.port.in.notes.ManageNoteTagsUseCase;
import ponto.application.port.out.NotesRepository;
import ponto.application.port.out.ReadCachePort;
import ponto.domain.model.common.CacheDomain;
import ponto.domain.model.notes.Note;

import java.util.List;
import java.util.function.IntSupplier;

public final class ManageNoteTagsInteractor implements ManageNoteTagsUseCase {
    private final NotesRepository repo;
    private final ReadCachePort cache;
    private final IntSupplier companyId;

    public ManageNoteTagsInteractor(NotesRepository repo, ReadCachePort cache, IntSupplier companyId) {
        this.repo = repo;
        this.cache = cache;
        this.companyId = companyId;
    }

    @Override
    public Note setTags(int id, List<Integer> tagIds) {
        Note n = repo.setTags(id, tagIds);
        cache.invalidate(companyId.getAsInt(), CacheDomain.NOTES);
        return n;
    }

    @Override
    public Note addTag(int id, int tagId) {
        Note n = repo.addTag(id, tagId);
        cache.invalidate(companyId.getAsInt(), CacheDomain.NOTES);
        return n;
    }
}
