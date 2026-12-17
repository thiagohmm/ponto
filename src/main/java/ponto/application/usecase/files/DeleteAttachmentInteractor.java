package ponto.application.usecase.files;

import ponto.application.port.in.files.DeleteAttachmentUseCase;
import ponto.application.port.out.AttachmentRepository;
import ponto.application.port.out.ReadCachePort;
import ponto.domain.model.common.CacheDomain;
import java.util.function.IntSupplier;

public final class DeleteAttachmentInteractor implements DeleteAttachmentUseCase {
    private final AttachmentRepository repo;
    private final ReadCachePort cache;
    private final IntSupplier companyId;

    public DeleteAttachmentInteractor(AttachmentRepository repo, ReadCachePort cache, IntSupplier companyId) {
        this.repo = repo;
        this.cache = cache;
        this.companyId = companyId;
    }

    @Override
    public void removeNoteFile(int id) {
        int cid = companyId.getAsInt();
        repo.removeNoteFile(cid, id);
        cache.invalidate(cid, CacheDomain.NOTES);
    }

    @Override
    public void removeCardFile(int id) {
        repo.removeCardFile(companyId.getAsInt(), id);
    }
}
