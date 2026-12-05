package ponto.application.usecase.files;

import ponto.application.port.in.files.GetStorageStatusQuery;
import ponto.application.port.out.AttachmentRepository;

public final class GetStorageStatusInteractor implements GetStorageStatusQuery {
    private final AttachmentRepository repo;
    public GetStorageStatusInteractor(AttachmentRepository repo) { this.repo = repo; }
    @Override public boolean configured() { return repo.configured(); }
    @Override public boolean storageUp() { return repo.storageUp(); }
    @Override public int pending() { return repo.pending(); }
    @Override public long maxUploadBytes() { return repo.maxUploadBytes(); }
    @Override public long maxDocumentBytes() { return repo.maxDocUploadBytes(); }
}
