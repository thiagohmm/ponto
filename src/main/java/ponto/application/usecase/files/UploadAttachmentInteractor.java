package ponto.application.usecase.files;

import ponto.application.port.in.files.UploadAttachmentUseCase;
import ponto.application.port.out.AttachmentRepository;
import ponto.application.port.out.ReadCachePort;
import ponto.domain.model.common.CacheDomain;
import ponto.domain.model.kanban.KanbanCardFile;
import ponto.domain.model.notes.NoteFile;
import java.util.function.IntSupplier;

public final class UploadAttachmentInteractor implements UploadAttachmentUseCase {
    private final AttachmentRepository repo;
    private final ReadCachePort cache;
    private final IntSupplier companyId;

    public UploadAttachmentInteractor(AttachmentRepository repo, ReadCachePort cache, IntSupplier companyId) {
        this.repo = repo;
        this.cache = cache;
        this.companyId = companyId;
    }

    @Override
    public NoteFile addNoteFile(int noteId, String name, String contentType, byte[] data) {
        int cid = companyId.getAsInt();
        NoteFile f = repo.addNoteFile(cid, noteId, name, contentType, data);
        cache.invalidate(cid, CacheDomain.NOTES);
        return f;
    }

    @Override
    public KanbanCardFile addCardFile(int cardId, String name, String contentType, byte[] data) {
        return repo.addCardFile(companyId.getAsInt(), cardId, name, contentType, data);
    }
}
