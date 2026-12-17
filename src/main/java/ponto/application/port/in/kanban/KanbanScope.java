package ponto.application.port.in.kanban;

/** Inbound ports for the kanban board context. */
public interface KanbanScope {
    ManageKanbanColumnUseCase manageKanbanColumn();
    CreateKanbanCardUseCase createKanbanCard();
    UpdateKanbanCardUseCase updateKanbanCard();
    MoveKanbanCardUseCase moveKanbanCard();
    BlockKanbanCardUseCase blockKanbanCard();
    DeleteKanbanCardUseCase deleteKanbanCard();
    GetKanbanBoardQuery getKanbanBoard();
}
