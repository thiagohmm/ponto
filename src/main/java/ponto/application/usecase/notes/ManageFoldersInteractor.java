package ponto.application.usecase.notes;

import ponto.application.port.in.notes.ManageFoldersUseCase;
import ponto.application.port.out.NotesRepository;
import ponto.application.port.out.ReadCachePort;
import ponto.application.port.out.TransactionPort;
import ponto.domain.model.common.CacheDomain;
import ponto.domain.model.notes.Folder;

import java.util.function.IntSupplier;

public final class ManageFoldersInteractor implements ManageFoldersUseCase {
    private final TransactionPort tx;
    private final NotesRepository repo;
    private final ReadCachePort cache;
    private final IntSupplier companyId;

    public ManageFoldersInteractor(TransactionPort tx, NotesRepository repo, ReadCachePort cache, IntSupplier companyId) {
        this.tx = tx;
        this.repo = repo;
        this.cache = cache;
        this.companyId = companyId;
    }

    @Override
    public Folder create(String name, Integer parent) {
        Folder f = repo.createFolder(name, parent);
        cache.invalidate(companyId.getAsInt(), CacheDomain.NOTES);
        return f;
    }

    @Override
    public Folder rename(int id, String name) {
        Folder f = repo.renameFolder(id, name);
        cache.invalidate(companyId.getAsInt(), CacheDomain.NOTES);
        return f;
    }

    @Override
    public Folder move(int id, Integer parent) {
        Folder f = repo.moveFolder(id, parent);
        cache.invalidate(companyId.getAsInt(), CacheDomain.NOTES);
        return f;
    }

    @Override
    public Folder update(int id, String name, Integer parent) {
        Folder f = tx.execute(() -> {
            if (name != null) repo.renameFolder(id, name);
            return repo.moveFolder(id, parent);
        });
        cache.invalidate(companyId.getAsInt(), CacheDomain.NOTES);
        return f;
    }

    @Override
    public void delete(int id) {
        repo.deleteFolder(id);
        cache.invalidate(companyId.getAsInt(), CacheDomain.NOTES);
    }
}
