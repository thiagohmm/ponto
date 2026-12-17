package ponto.application.port.in.documents;

import ponto.domain.model.documents.DocFile;

public interface ManageDocumentsUseCase {
    DocFile add(String name, String contentType, byte[] data);
    DocFile rename(int id, String name);
    void remove(int id);
}