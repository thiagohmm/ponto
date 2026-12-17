package ponto.application.port.in.kanban;

import ponto.domain.model.kanban.KanbanCard;

public interface MoveKanbanCardUseCase {
    KanbanCard execute(int id, int columnId, int position);
}
