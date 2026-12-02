package ponto.application.port.in.kanban;

import ponto.domain.model.KanbanCard;

public interface MoveKanbanCardUseCase {
    KanbanCard execute(int id, int columnId, int position);
}
