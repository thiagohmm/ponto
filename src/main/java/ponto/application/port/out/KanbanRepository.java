package ponto.application.port.out;

import ponto.domain.model.kanban.KanbanCard;
import ponto.domain.model.kanban.KanbanColumn;

import java.util.List;

/** Outbound port for per-company kanban board persistence. */
public interface KanbanRepository {
    List<KanbanColumn> columns();
    List<KanbanCard> cards();
    KanbanColumn createColumn(String name);
    KanbanColumn updateColumn(int id, String name, Integer position);
    void deleteColumn(int id);
    KanbanCard createCard(String title, String body, int columnId);
    KanbanCard updateCard(int id, String title, String body, String done, String due, String project, int revision);
    KanbanCard moveCard(int id, int columnId, int position);
    KanbanCard blockCard(int id, String kind, String reason);
    KanbanCard unblockCard(int id);
    KanbanCard byId(int id);
    void deleteCard(int id);
    List<String> activityOn(String iso);
}
