package ponto.application.usecase.files;

import ponto.application.port.in.files.DownloadAttachmentQuery;
import ponto.application.port.out.AttachmentRepository;
import java.util.function.IntSupplier;

public final class DownloadAttachmentInteractor implements DownloadAttachmentQuery {
    private final AttachmentRepository repo;
    private final IntSupplier companyId;

    public DownloadAttachmentInteractor(AttachmentRepository repo, IntSupplier companyId) {
        this.repo = repo;
        this.companyId = companyId;
    }

    @Override public byte[] downloadNoteFile(int id) { return repo.downloadNoteFile(companyId.getAsInt(), id); }
    @Override public byte[] downloadCardFile(int id) { return repo.downloadCardFile(companyId.getAsInt(), id); }
}
