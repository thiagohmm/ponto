package ponto.application.usecase.documents;

import ponto.application.port.in.documents.ListDocumentsQuery;
import ponto.application.port.out.DocumentRepository;
import ponto.domain.model.documents.DocFile;
import ponto.domain.model.documents.DocTag;
import java.util.List;
import java.util.Map;
import java.util.function.IntSupplier;

public final class ListDocumentsInteractor implements ListDocumentsQuery {
    private final DocumentRepository repo;
    private final IntSupplier companyId;

    public ListDocumentsInteractor(DocumentRepository repo, IntSupplier companyId) {
        this.repo = repo;
        this.companyId = companyId;
    }

    @Override public List<DocFile> list(String q, Integer tagId) { return repo.listDocs(companyId.getAsInt(), q, tagId); }
    @Override public DocFile byId(int id) { return repo.mustDoc(companyId.getAsInt(), id); }
    @Override public String state(int id) { return repo.docState(companyId.getAsInt(), id); }
    @Override public Map<Integer, String> statesFor(List<Integer> docIds) { return repo.docStates(companyId.getAsInt(), docIds); }
    @Override public Map<Integer, List<DocTag>> tagsFor(List<Integer> docIds) { return repo.docTags(companyId.getAsInt(), docIds); }
}