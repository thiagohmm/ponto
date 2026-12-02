package ponto.application.port.in.kanban;

import ponto.domain.model.KanbanCard;

public interface UpdateKanbanCardUseCase {
    KanbanCard execute(int id, String title, String body, String done, int revision);
}
