package ponto.application.port.in.kanban;

import ponto.domain.model.kanban.KanbanCard;
import ponto.domain.model.kanban.KanbanColumn;
import java.time.LocalDate;
import java.util.List;

public interface GetKanbanBoardQuery {
    List<KanbanColumn> columns();
    List<KanbanCard> cards();
    KanbanCard cardById(int id);
    List<String> activityOn(LocalDate dia);
}
