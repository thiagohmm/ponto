package ponto.application.port.out;

import ponto.domain.model.documents.DocFile;
import ponto.domain.model.documents.DocTag;

import java.util.Collection;
import java.util.List;
import java.util.Map;

/** Outbound port for the documents section and its tags. */
public interface DocumentRepository {
    List<DocFile> listDocs(int companyId, String q, Integer tagId);
    DocFile addDoc(int companyId, String name, String contentType, byte[] data);
    DocFile mustDoc(int companyId, int id);
    byte[] downloadDoc(int companyId, int id);
    DocFile renameDoc(int companyId, int id, String name);
    void removeDoc(int companyId, int id);
    String docState(int companyId, int id);
    Map<Integer, String> docStates(int companyId, Collection<Integer> docIds);

    List<DocTag> listDocTags(int companyId);
    DocTag addDocTag(int companyId, String name, String color);
    DocTag updateDocTag(int companyId, int id, String name, String color);
    void removeDocTag(int companyId, int id);
    Map<Integer, List<DocTag>> docTags(int companyId, Collection<Integer> docIds);
    DocFile setDocTags(int companyId, int docId, List<Integer> tagIds);
}