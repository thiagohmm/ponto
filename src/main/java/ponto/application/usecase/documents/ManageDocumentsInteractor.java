package ponto.application.usecase.documents;

import ponto.application.port.in.documents.ManageDocumentsUseCase;
import ponto.application.port.out.DocumentRepository;
import ponto.domain.model.documents.DocFile;
import java.util.function.IntSupplier;

public final class ManageDocumentsInteractor implements ManageDocumentsUseCase {
    private final DocumentRepository repo;
    private final IntSupplier companyId;

    public ManageDocumentsInteractor(DocumentRepository repo, IntSupplier companyId) {
        this.repo = repo;
        this.companyId = companyId;
    }

    @Override public DocFile add(String name, String contentType, byte[] data) {
        return repo.addDoc(companyId.getAsInt(), name, contentType, data);
    }
    @Override public DocFile rename(int id, String name) { return repo.renameDoc(companyId.getAsInt(), id, name); }
    @Override public void remove(int id) { repo.removeDoc(companyId.getAsInt(), id); }
}