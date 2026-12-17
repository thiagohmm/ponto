package ponto.application.port.in.notes;

import ponto.domain.model.notes.Tag;

public interface ManageTagsUseCase {
    Tag create(String name, String color);
    Tag rename(int id, String name, String color);
    void delete(int id);
}
