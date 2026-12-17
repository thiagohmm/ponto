package ponto.application.port.in.documents;

import ponto.domain.model.documents.DocFile;
import ponto.domain.model.documents.DocTag;

import java.util.List;

public interface ManageDocTagsUseCase {
    List<DocTag> list();
    DocTag create(String name, String color);
    DocTag rename(int id, String name, String color);
    void delete(int id);
    DocFile setTags(int docId, List<Integer> tagIds);
}