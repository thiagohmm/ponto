package ponto.application.usecase.notes;

import ponto.application.port.in.notes.DeleteNoteUseCase;
import ponto.application.port.out.AttachmentRepository;
import ponto.application.port.out.NotesRepository;
import ponto.application.port.out.ReadCachePort;
import ponto.application.port.out.TransactionPort;
import ponto.domain.model.common.CacheDomain;

import java.util.function.IntSupplier;

public final class DeleteNoteInteractor implements DeleteNoteUseCase {
    private final TransactionPort tx;
    private final NotesRepository notes;
    private final AttachmentRepository attachments;
    private final ReadCachePort cache;
    private final IntSupplier companyId;

    public DeleteNoteInteractor(TransactionPort tx, NotesRepository notes, AttachmentRepository attachments,
                                ReadCachePort cache, IntSupplier companyId) {
        this.tx = tx;
        this.notes = notes;
        this.attachments = attachments;
        this.cache = cache;
        this.companyId = companyId;
    }

    @Override
    public void execute(int id) {
        int cid = companyId.getAsInt();
        tx.executeVoid(() -> {
            notes.byId(id);
            attachments.scheduleNoteDeletion(cid, id);
            notes.delete(id);
        });
        cache.invalidate(cid, CacheDomain.NOTES, CacheDomain.DIARIO, CacheDomain.TICKETS);
        attachments.kick();
    }
}
