package ponto.bootstrap;

import ponto.adapter.out.persistence.Db;

import ponto.application.port.in.files.*;
import ponto.application.port.out.AttachmentRepository;
import ponto.application.port.out.ReadCachePort;
import ponto.application.usecase.files.*;

/** Composition root for the file attachments context. */
final class FilesWiring {

    private final UploadAttachmentUseCase uploadAttachment;
    private final DeleteAttachmentUseCase deleteAttachment;
    private final RetryStorageJobsUseCase retryStorageJobs;
    private final ListAttachmentsQuery listAttachments;
    private final DownloadAttachmentQuery downloadAttachment;
    private final GetStorageStatusQuery getStorageStatus;

    FilesWiring(Db db, AttachmentRepository attachments, ReadCachePort cache) {
        this.uploadAttachment = new UploadAttachmentInteractor(attachments, cache, db::company);
        this.deleteAttachment = new DeleteAttachmentInteractor(attachments, cache, db::company);
        this.retryStorageJobs = new RetryStorageJobsInteractor(attachments);
        this.listAttachments = new ListAttachmentsInteractor(attachments, db::company);
        this.downloadAttachment = new DownloadAttachmentInteractor(attachments, db::company);
        this.getStorageStatus = new GetStorageStatusInteractor(attachments);
    }

    UploadAttachmentUseCase uploadAttachment() { return uploadAttachment; }
    DeleteAttachmentUseCase deleteAttachment() { return deleteAttachment; }
    RetryStorageJobsUseCase retryStorageJobs() { return retryStorageJobs; }
    ListAttachmentsQuery listAttachments() { return listAttachments; }
    DownloadAttachmentQuery downloadAttachment() { return downloadAttachment; }
    GetStorageStatusQuery getStorageStatus() { return getStorageStatus; }
}
