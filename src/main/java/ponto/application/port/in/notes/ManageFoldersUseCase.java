package ponto.application.port.in.notes;

import ponto.domain.model.notes.Folder;

public interface ManageFoldersUseCase {
    Folder create(String name, Integer parent);
    Folder rename(int id, String name);
    Folder move(int id, Integer parent);
    Folder update(int id, String name, Integer parent);
    void delete(int id);
}
