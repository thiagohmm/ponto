package ponto.adapter.out.persistence;

import ponto.application.port.out.SupportTicketRepository;
import ponto.domain.exception.Bad;
import ponto.domain.exception.Conflict;
import ponto.domain.exception.NotFound;
import ponto.domain.exception.Problema;
import ponto.domain.model.common.Str;
import ponto.domain.model.tickets.SupportTicket;
import ponto.domain.model.tickets.SupportTicketStatus;
import ponto.domain.model.common.Time;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/** JDBC adapter for per-company support ticket links. */
public final class SupportTicketsStore implements SupportTicketRepository {

    private static final String SELECT_COLS =
            "t.id, t.code, t.title, t.url, t.status, t.system, t.opened_at, t.notes, "
            + "t.note_id, n.title AS note_title, t.kanban_card_id, kc.title AS kanban_card_title, "
            + "t.revision, t.crea, t.upd";

    private static final String FROM_JOIN =
            "FROM support_ticket t "
            + "LEFT JOIN note n ON n.id = t.note_id AND n.company_id = t.company_id "
            + "LEFT JOIN kanban_card kc ON kc.id = t.kanban_card_id AND kc.company_id = t.company_id";

    private static final String ORDER_BY =
            "ORDER BY CASE WHEN t.status IN ('resolvido','fechado') THEN 1 ELSE 0 END ASC, "
            + "t.opened_at DESC, t.id DESC";

    private final Db db;
    private final Object lock;

    public SupportTicketsStore(Db db, Object lock) {
        this.db = db;
        this.lock = lock;
    }

    @Override
    public List<SupportTicket> list(String query, SupportTicketStatus status, String system) {
        synchronized (lock) {
            return db.transaction(() -> {
                StringBuilder sql = new StringBuilder("SELECT " + SELECT_COLS + " " + FROM_JOIN + " WHERE t.company_id = ?");
                List<Object> args = new ArrayList<>();
                args.add(db.company());
                if (status != null) {
                    sql.append(" AND t.status = ?");
                    args.add(status.code());
                } else {
                    // Sem filtro de status = lista padrão: arquivados só aparecem
                    // quando o filtro é explicitamente 'arquivado'.
                    sql.append(" AND t.status <> 'arquivado'");
                }
                if (system != null && !system.isBlank()) {
                    sql.append(" AND lower(t.system) = lower(?)");
                    args.add(system.trim());
                }
                if (query != null && !query.isBlank()) {
                    String pattern = "%" + query.trim().toLowerCase() + "%";
                    sql.append(" AND (lower(t.code) LIKE ? OR lower(t.title) LIKE ? OR lower(t.url) LIKE ? "
                            + "OR lower(t.system) LIKE ? OR lower(t.notes) LIKE ?)");
                    args.add(pattern);
                    args.add(pattern);
                    args.add(pattern);
                    args.add(pattern);
                    args.add(pattern);
                }
                sql.append(" ").append(ORDER_BY);
                return rows(sql.toString(), args.toArray());
            });
        }
    }

    @Override
    public List<String> listSystems() {
        synchronized (lock) {
            return db.transaction(() -> {
                String sql = "SELECT system FROM support_ticket "
                        + "WHERE company_id = ? AND system <> '' AND status <> 'arquivado' "
                        + "GROUP BY system ORDER BY lower(system), system";
                try (var q = db.conn().prepareStatement(sql)) {
                    q.setInt(1, db.company());
                    try (var rs = q.executeQuery()) {
                        List<String> out = new ArrayList<>();
                        while (rs.next()) out.add(rs.getString(1));
                        return out;
                    }
                } catch (SQLException e) {
                    throw new Problema(Db.clean(e.getMessage()));
                }
            });
        }
    }

    @Override
    public SupportTicket byId(int id) {
        synchronized (lock) {
            return db.transaction(() -> must(id));
        }
    }

    @Override
    public SupportTicket create(String code, String title, String url, SupportTicketStatus status,
                                String system, LocalDate openedAt, String notes,
                                Integer noteId, Integer kanbanCardId) {
        synchronized (lock) {
            return db.transaction(() -> {
                validateLinks(noteId, kanbanCardId);
                String now = Str.iso(Time.today()) + " " + Str.t(Time.now());
                int id = insert(
                        "INSERT INTO support_ticket(company_id, code, title, url, status, system, opened_at, notes, "
                                + "note_id, kanban_card_id, revision, crea, upd) "
                                + "VALUES(?,?,?,?,?,?,?,?,?,?,1,?,?)",
                        db.company(), code, title, url, status.code(), system, Str.iso(openedAt), notes,
                        noteId, kanbanCardId, now, now);
                return must(id);
            });
        }
    }

    @Override
    public SupportTicket update(int id, String code, String title, String url, SupportTicketStatus status,
                                String system, LocalDate openedAt, String notes,
                                Integer noteId, Integer kanbanCardId, int revision) {
        synchronized (lock) {
            return db.transaction(() -> {
                must(id);
                validateLinks(noteId, kanbanCardId);
                String now = Str.iso(Time.today()) + " " + Str.t(Time.now());
                int updated = write(
                        "UPDATE support_ticket SET code=?, title=?, url=?, status=?, system=?, opened_at=?, notes=?, "
                                + "note_id=?, kanban_card_id=?, revision=revision+1, upd=? "
                                + "WHERE id=? AND company_id=? AND revision=?",
                        code, title, url, status.code(), system, Str.iso(openedAt), notes,
                        noteId, kanbanCardId, now, id, db.company(), revision);
                if (updated == 0) {
                    throw new Conflict("chamado foi alterado em outra aba; recarregue antes de salvar");
                }
                return must(id);
            });
        }
    }

    @Override
    public SupportTicket updateStatus(int id, SupportTicketStatus status, int revision) {
        synchronized (lock) {
            return db.transaction(() -> {
                must(id);
                String now = Str.iso(Time.today()) + " " + Str.t(Time.now());
                int updated = write(
                        "UPDATE support_ticket SET status=?, revision=revision+1, upd=? "
                                + "WHERE id=? AND company_id=? AND revision=?",
                        status.code(), now, id, db.company(), revision);
                if (updated == 0) {
                    throw new Conflict("chamado foi alterado em outra aba; recarregue antes de salvar");
                }
                return must(id);
            });
        }
    }

    @Override
    public void delete(int id) {
        synchronized (lock) {
            db.transaction(() -> {
                int removed = write("DELETE FROM support_ticket WHERE id=? AND company_id=?", id, db.company());
                if (removed == 0) throw new NotFound("chamado " + id + " não existe");
                return null;
            });
        }
    }

    private void validateLinks(Integer noteId, Integer kanbanCardId) {
        if (noteId != null && !existsInCompany("note", noteId)) {
            throw new Bad("nota vinculada não existe nesta empresa");
        }
        if (kanbanCardId != null && !existsInCompany("kanban_card", kanbanCardId)) {
            throw new Bad("card do Kanban vinculado não existe nesta empresa");
        }
    }

    private boolean existsInCompany(String table, int id) {
        try (var q = db.conn().prepareStatement("SELECT 1 FROM " + table + " WHERE id=? AND company_id=?")) {
            q.setInt(1, id);
            q.setInt(2, db.company());
            try (var rs = q.executeQuery()) {
                return rs.next();
            }
        } catch (SQLException e) {
            throw new Problema(Db.clean(e.getMessage()));
        }
    }

    private SupportTicket must(int id) {
        List<SupportTicket> list = rows(
                "SELECT " + SELECT_COLS + " " + FROM_JOIN + " WHERE t.id = ? AND t.company_id = ?",
                id, db.company());
        if (list.isEmpty()) throw new NotFound("chamado " + id + " não existe");
        return list.getFirst();
    }

    private List<SupportTicket> rows(String sql, Object... args) {
        try (var q = db.conn().prepareStatement(sql)) {
            bind(q, args);
            try (var rs = q.executeQuery()) {
                List<SupportTicket> out = new ArrayList<>();
                while (rs.next()) out.add(map(rs));
                return out;
            }
        } catch (SQLException e) {
            throw new Problema(Db.clean(e.getMessage()));
        }
    }

    private int write(String sql, Object... args) {
        try (var q = db.conn().prepareStatement(sql)) {
            bind(q, args);
            return q.executeUpdate();
        } catch (SQLException e) {
            throw new Problema(Db.clean(e.getMessage()));
        }
    }

    private int insert(String sql, Object... args) {
        try (var q = db.conn().prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
            bind(q, args);
            q.executeUpdate();
            try (var ks = q.getGeneratedKeys()) {
                return ks.next() ? ks.getInt(1) : 0;
            }
        } catch (SQLException e) {
            throw new Problema(Db.clean(e.getMessage()));
        }
    }

    private static void bind(PreparedStatement q, Object[] args) throws SQLException {
        for (int i = 0; i < args.length; i++) {
            Object a = args[i];
            int n = i + 1;
            if (a == null) q.setNull(n, Types.INTEGER);
            else if (a instanceof Integer v) q.setInt(n, v);
            else q.setString(n, a.toString());
        }
    }

    private static SupportTicket map(ResultSet rs) throws SQLException {
        int rawNoteId = rs.getInt("note_id");
        Integer noteId = rs.wasNull() ? null : rawNoteId;
        int rawCardId = rs.getInt("kanban_card_id");
        Integer kanbanCardId = rs.wasNull() ? null : rawCardId;
        LocalDate openedAt = LocalDate.parse(rs.getString("opened_at"));
        return new SupportTicket(
                rs.getInt("id"),
                nz(rs.getString("code")),
                nz(rs.getString("title")),
                nz(rs.getString("url")),
                SupportTicketStatus.fromCode(rs.getString("status")),
                nz(rs.getString("system")),
                openedAt,
                nz(rs.getString("notes")),
                noteId,
                noteId == null ? "" : nz(rs.getString("note_title")),
                kanbanCardId,
                kanbanCardId == null ? "" : nz(rs.getString("kanban_card_title")),
                rs.getInt("revision"),
                nz(rs.getString("crea")),
                nz(rs.getString("upd"))
        );
    }

    private static String nz(String s) { return s == null ? "" : s; }
}
