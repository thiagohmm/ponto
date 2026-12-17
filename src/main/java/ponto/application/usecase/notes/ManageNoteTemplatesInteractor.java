package ponto.application.usecase.notes;

import ponto.application.port.in.notes.ManageNoteTemplatesUseCase;
import ponto.application.port.out.NotesRepository;
import ponto.application.port.out.ReadCachePort;
import ponto.domain.model.common.CacheDomain;
import ponto.domain.model.notes.NoteTemplate;

import java.util.function.IntSupplier;

public final class ManageNoteTemplatesInteractor implements ManageNoteTemplatesUseCase {
    private final NotesRepository repo;
    private final ReadCachePort cache;
    private final IntSupplier companyId;

    public ManageNoteTemplatesInteractor(NotesRepository repo, ReadCachePort cache, IntSupplier companyId) {
        this.repo = repo;
        this.cache = cache;
        this.companyId = companyId;
    }

    @Override
    public NoteTemplate create(String name, String body) {
        NoteTemplate t = repo.createTemplate(name, body);
        cache.invalidate(companyId.getAsInt(), CacheDomain.NOTES);
        return t;
    }

    @Override
    public NoteTemplate update(int id, String name, String body) {
        NoteTemplate t = repo.updateTemplate(id, name, body);
        cache.invalidate(companyId.getAsInt(), CacheDomain.NOTES);
        return t;
    }

    @Override
    public void delete(int id) {
        repo.deleteTemplate(id);
        cache.invalidate(companyId.getAsInt(), CacheDomain.NOTES);
    }
}
