package ponto.application.port.in.documents;

/** Inbound ports for the documents context. */
public interface DocumentsScope {
    ListDocumentsQuery listDocuments();
    ManageDocumentsUseCase manageDocuments();
    DownloadDocumentQuery downloadDocument();
    ManageDocTagsUseCase manageDocTags();
}
