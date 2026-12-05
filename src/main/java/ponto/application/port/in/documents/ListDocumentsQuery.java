package ponto.application.port.in.documents;

import ponto.domain.model.DocFile;
import ponto.domain.model.DocTag;

import java.util.List;
import java.util.Map;

public interface ListDocumentsQuery {
    List<DocFile> list(String q, Integer tagId);
    DocFile byId(int id);
    String state(int id);
    Map<Integer, String> statesFor(List<Integer> docIds);
    Map<Integer, List<DocTag>> tagsFor(List<Integer> docIds);
}