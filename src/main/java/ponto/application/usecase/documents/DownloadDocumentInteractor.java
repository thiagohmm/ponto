package ponto.application.usecase.documents;

import ponto.application.port.in.documents.DownloadDocumentQuery;
import ponto.application.port.out.DocumentRepository;
import java.util.function.IntSupplier;

public final class DownloadDocumentInteractor implements DownloadDocumentQuery {
    private final DocumentRepository repo;
    private final IntSupplier companyId;

    public DownloadDocumentInteractor(DocumentRepository repo, IntSupplier companyId) {
        this.repo = repo;
        this.companyId = companyId;
    }

    @Override public byte[] download(int id) { return repo.downloadDoc(companyId.getAsInt(), id); }
}