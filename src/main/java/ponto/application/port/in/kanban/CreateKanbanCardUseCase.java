package ponto.application.port.in.kanban;

import ponto.domain.model.kanban.KanbanCard;

public interface CreateKanbanCardUseCase {
    KanbanCard execute(String title, String body, int columnId);
}
