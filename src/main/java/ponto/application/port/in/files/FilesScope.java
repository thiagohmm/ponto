package ponto.application.port.in.files;

/** Inbound ports for the file attachments context. */
public interface FilesScope {
    UploadAttachmentUseCase uploadAttachment();
    DeleteAttachmentUseCase deleteAttachment();
    RetryStorageJobsUseCase retryStorageJobs();
    ListAttachmentsQuery listAttachments();
    DownloadAttachmentQuery downloadAttachment();
    GetStorageStatusQuery getStorageStatus();
}
