package ponto.application.port.in.kanban;

import ponto.domain.model.kanban.KanbanCard;

public interface BlockKanbanCardUseCase {
    KanbanCard block(int id, String kind, String reason);
    KanbanCard unblock(int id);
}
