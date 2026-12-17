package ponto.application.usecase.documents;

import ponto.application.port.in.documents.ManageDocTagsUseCase;
import ponto.application.port.out.DocumentRepository;
import ponto.domain.model.documents.DocFile;
import ponto.domain.model.documents.DocTag;
import java.util.List;
import java.util.function.IntSupplier;

public final class ManageDocTagsInteractor implements ManageDocTagsUseCase {
    private final DocumentRepository repo;
    private final IntSupplier companyId;

    public ManageDocTagsInteractor(DocumentRepository repo, IntSupplier companyId) {
        this.repo = repo;
        this.companyId = companyId;
    }

    @Override public List<DocTag> list() { return repo.listDocTags(companyId.getAsInt()); }
    @Override public DocTag create(String name, String color) { return repo.addDocTag(companyId.getAsInt(), name, color); }
    @Override public DocTag rename(int id, String name, String color) { return repo.updateDocTag(companyId.getAsInt(), id, name, color); }
    @Override public void delete(int id) { repo.removeDocTag(companyId.getAsInt(), id); }
    @Override public DocFile setTags(int docId, List<Integer> tagIds) { return repo.setDocTags(companyId.getAsInt(), docId, tagIds); }
}