package ponto.application.usecase.files;

import ponto.application.port.in.files.RetryStorageJobsUseCase;
import ponto.application.port.out.AttachmentRepository;

public final class RetryStorageJobsInteractor implements RetryStorageJobsUseCase {
    private final AttachmentRepository repo;
    public RetryStorageJobsInteractor(AttachmentRepository repo) { this.repo = repo; }
    @Override public void execute() { repo.retry(); }
}
