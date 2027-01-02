package ponto.application.port.in.kanban;

import ponto.domain.model.kanban.KanbanCard;

public interface UpdateKanbanCardUseCase {
    KanbanCard execute(int id, String title, String body, String done, String due, String project, int revision);
}
