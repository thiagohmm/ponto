package ponto.application.port.in.kanban;

import ponto.domain.model.kanban.KanbanColumn;

public interface ManageKanbanColumnUseCase {
    KanbanColumn create(String name);
    KanbanColumn update(int id, String name, Integer position);
    void delete(int id);
    void deleteOnly(int id);
}
