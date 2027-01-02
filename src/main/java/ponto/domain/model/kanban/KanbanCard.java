package ponto.domain.model.kanban;

import java.util.List;

/** One card on a company's kanban board. Independent of markdown notes. */
public record KanbanCard(int id, int columnId, String title, String body, String done, String due, String project, int position,
                         int revision, String crea, String upd, List<KanbanBlock> blocks) {
    public KanbanCard {
        blocks = blocks == null ? List.of() : List.copyOf(blocks);
        done = done == null ? "" : done;
        due = due == null ? "" : due;
        project = project == null ? "" : project;
    }

    public boolean blocked() { return blocks.stream().anyMatch(KanbanBlock::open); }

    public KanbanCard withBlocks(List<KanbanBlock> next) {
        return new KanbanCard(id, columnId, title, body, done, due, project, position, revision, crea, upd, next);
    }

    /** Normalizes an optional due date: empty stays empty, ISO dates are kept, anything else is refused. */
    public static String checkDue(String due) {
        String d = due == null ? "" : due.trim();
        if (d.isEmpty()) return "";
        try { return java.time.LocalDate.parse(d).toString(); }
        catch (java.time.format.DateTimeParseException e) {
            throw new ponto.domain.exception.Bad("vencimento inválido — use AAAA-MM-DD");
        }
    }

    /** Normalizes the optional project: empty stays empty, otherwise trimmed and lowercased. */
    public static String checkProject(String project) {
        String p = project == null ? "" : project.trim();
        if (p.length() > 60) throw new ponto.domain.exception.Bad("projeto longo demais (máximo 60 caracteres)");
        return p.toLowerCase(java.util.Locale.ROOT);
    }
}