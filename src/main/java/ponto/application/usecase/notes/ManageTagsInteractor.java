package ponto.application.usecase.notes;

import ponto.application.port.in.notes.ManageTagsUseCase;
import ponto.application.port.out.NotesRepository;
import ponto.application.port.out.ReadCachePort;
import ponto.domain.model.common.CacheDomain;
import ponto.domain.model.notes.Tag;

import java.util.function.IntSupplier;

public final class ManageTagsInteractor implements ManageTagsUseCase {
    private final NotesRepository repo;
    private final ReadCachePort cache;
    private final IntSupplier companyId;

    public ManageTagsInteractor(NotesRepository repo, ReadCachePort cache, IntSupplier companyId) {
        this.repo = repo;
        this.cache = cache;
        this.companyId = companyId;
    }

    @Override
    public Tag create(String name, String color) {
        Tag t = repo.createTag(name, color);
        cache.invalidate(companyId.getAsInt(), CacheDomain.NOTES);
        return t;
    }

    @Override
    public Tag rename(int id, String name, String color) {
        Tag t = repo.renameTag(id, name, color);
        cache.invalidate(companyId.getAsInt(), CacheDomain.NOTES);
        return t;
    }

    @Override
    public void delete(int id) {
        repo.deleteTag(id);
        cache.invalidate(companyId.getAsInt(), CacheDomain.NOTES);
    }
}
