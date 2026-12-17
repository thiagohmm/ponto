package ponto.bootstrap;

import ponto.adapter.out.persistence.Db;

import ponto.application.port.in.kanban.*;
import ponto.application.port.out.AttachmentRepository;
import ponto.application.port.out.KanbanRepository;
import ponto.application.port.out.ReadCachePort;
import ponto.application.usecase.kanban.*;

/** Composition root for the kanban board context. */
final class KanbanWiring {

    private final ManageKanbanColumnUseCase manageKanbanColumn;
    private final CreateKanbanCardUseCase createKanbanCard;
    private final UpdateKanbanCardUseCase updateKanbanCard;
    private final MoveKanbanCardUseCase moveKanbanCard;
    private final BlockKanbanCardUseCase blockKanbanCard;
    private final DeleteKanbanCardUseCase deleteKanbanCard;
    private final GetKanbanBoardQuery getKanbanBoard;

    KanbanWiring(Db db, KanbanRepository repo, AttachmentRepository attachments, ReadCachePort cache) {
        this.manageKanbanColumn = new ManageKanbanColumnInteractor(db, repo, attachments, cache, db::company);
        this.createKanbanCard = new CreateKanbanCardInteractor(repo, cache, db::company);
        this.updateKanbanCard = new UpdateKanbanCardInteractor(repo, cache, db::company);
        this.moveKanbanCard = new MoveKanbanCardInteractor(repo, cache, db::company);
        this.blockKanbanCard = new BlockKanbanCardInteractor(repo, cache, db::company);
        this.deleteKanbanCard = new DeleteKanbanCardInteractor(db, repo, attachments, cache, db::company);
        this.getKanbanBoard = new GetKanbanBoardInteractor(repo, cache, db::company);
    }

    ManageKanbanColumnUseCase manageKanbanColumn() { return manageKanbanColumn; }
    CreateKanbanCardUseCase createKanbanCard() { return createKanbanCard; }
    UpdateKanbanCardUseCase updateKanbanCard() { return updateKanbanCard; }
    MoveKanbanCardUseCase moveKanbanCard() { return moveKanbanCard; }
    BlockKanbanCardUseCase blockKanbanCard() { return blockKanbanCard; }
    DeleteKanbanCardUseCase deleteKanbanCard() { return deleteKanbanCard; }
    GetKanbanBoardQuery getKanbanBoard() { return getKanbanBoard; }
}
