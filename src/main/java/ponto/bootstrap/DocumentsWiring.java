package ponto.bootstrap;

import ponto.adapter.out.persistence.Db;

import ponto.application.port.in.documents.*;
import ponto.application.port.out.DocumentRepository;
import ponto.application.usecase.documents.*;

/** Composition root for the documents context. */
final class DocumentsWiring {

    private final ListDocumentsQuery listDocuments;
    private final ManageDocumentsUseCase manageDocuments;
    private final DownloadDocumentQuery downloadDocument;
    private final ManageDocTagsUseCase manageDocTags;

    DocumentsWiring(Db db, DocumentRepository repo) {
        this.listDocuments = new ListDocumentsInteractor(repo, db::company);
        this.manageDocuments = new ManageDocumentsInteractor(repo, db::company);
        this.downloadDocument = new DownloadDocumentInteractor(repo, db::company);
        this.manageDocTags = new ManageDocTagsInteractor(repo, db::company);
    }

    ListDocumentsQuery listDocuments() { return listDocuments; }
    ManageDocumentsUseCase manageDocuments() { return manageDocuments; }
    DownloadDocumentQuery downloadDocument() { return downloadDocument; }
    ManageDocTagsUseCase manageDocTags() { return manageDocTags; }
}
