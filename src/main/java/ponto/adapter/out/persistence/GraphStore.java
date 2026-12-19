package ponto.adapter.out.persistence;

import ponto.application.port.out.GraphRepository;
import ponto.domain.exception.Problema;
import ponto.domain.model.graph.GraphAssembler;
import ponto.domain.model.graph.GraphEdge;
import ponto.domain.model.graph.GraphNode;
import ponto.domain.model.graph.GraphView;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Knowledge graph per company. Shares Service's lock: the JDBC connection is
 * not thread-safe. Every query is scoped by company and capped with slack
 * (limit * 2); the {@link GraphAssembler} does the final cut.
 */
public final class GraphStore implements GraphRepository {

    private final Db db;
    private final Object lock;

    public GraphStore(Db db, Object lock) { this.db = db; this.lock = lock; }

    @Override
    public GraphView load(int companyId, Set<String> kinds, int limit) {
        return db.transaction(() -> {
            int slack = Math.max(1, limit) * 2;
            List<GraphNode> nodes = new ArrayList<>();
            List<GraphEdge> edges = new ArrayList<>();

            if (kinds.contains("note")) {
                query("SELECT id, title FROM note WHERE company_id=? ORDER BY upd DESC LIMIT ?",
                        rs -> nodes.add(node("note", rs.getInt("id"), rs.getString("title"))), companyId, slack);
                query("SELECT l.source_note_id, l.target_note_id, l.kind FROM note_link l "
                        + "JOIN note s ON s.id=l.source_note_id WHERE s.company_id=? LIMIT ?",
                        rs -> edges.add(new GraphEdge(key("note", rs.getInt("source_note_id")),
                                key("note", rs.getInt("target_note_id")), nz(rs.getString("kind")))),
                        companyId, slack);
            }
            if (kinds.contains("card")) {
                query("SELECT id, title FROM kanban_card WHERE company_id=? ORDER BY upd DESC LIMIT ?",
                        rs -> nodes.add(node("card", rs.getInt("id"), rs.getString("title"))), companyId, slack);
            }
            if (kinds.contains("ticket")) {
                query("SELECT id, title, note_id, kanban_card_id FROM support_ticket "
                        + "WHERE company_id=? ORDER BY opened_at DESC, id DESC LIMIT ?",
                        rs -> {
                            int id = rs.getInt("id");
                            nodes.add(node("ticket", id, rs.getString("title")));
                            int noteId = rs.getInt("note_id");
                            if (!rs.wasNull()) edges.add(new GraphEdge(key("ticket", id), key("note", noteId), "ticket-note"));
                            int cardId = rs.getInt("kanban_card_id");
                            if (!rs.wasNull()) edges.add(new GraphEdge(key("ticket", id), key("card", cardId), "ticket-card"));
                        }, companyId, slack);
            }
            if (kinds.contains("doc")) {
                query("SELECT id, name FROM doc_file WHERE company_id=? AND state='ready' ORDER BY id DESC LIMIT ?",
                        rs -> nodes.add(node("doc", rs.getInt("id"), rs.getString("name"))), companyId, slack);
            }
            if (kinds.contains("note-file")) {
                query("SELECT f.id, f.name, f.note_id FROM note_file f JOIN note n ON n.id=f.note_id "
                        + "WHERE n.company_id=? AND f.state='ready' LIMIT ?",
                        rs -> {
                            int id = rs.getInt("id");
                            nodes.add(node("note-file", id, rs.getString("name")));
                            edges.add(new GraphEdge(key("note", rs.getInt("note_id")), key("note-file", id), "note-file"));
                        }, companyId, slack);
            }
            if (kinds.contains("card-file")) {
                query("SELECT f.id, f.name, f.card_id FROM kanban_card_file f JOIN kanban_card c ON c.id=f.card_id "
                        + "WHERE c.company_id=? AND f.state='ready' LIMIT ?",
                        rs -> {
                            int id = rs.getInt("id");
                            nodes.add(node("card-file", id, rs.getString("name")));
                            edges.add(new GraphEdge(key("card", rs.getInt("card_id")), key("card-file", id), "card-file"));
                        }, companyId, slack);
            }
            if (kinds.contains("tag")) {
                query("SELECT nt.note_id, nt.tag_id, t.name FROM note_tag nt "
                        + "JOIN note n ON n.id=nt.note_id JOIN tag t ON t.id=nt.tag_id WHERE n.company_id=? LIMIT ?",
                        rs -> {
                            nodes.add(node("tag", rs.getInt("tag_id"), rs.getString("name")));
                            edges.add(new GraphEdge(key("note", rs.getInt("note_id")), key("tag", rs.getInt("tag_id")), "note-tag"));
                        }, companyId, slack);
            }
            if (kinds.contains("doc-tag")) {
                query("SELECT l.doc_id, l.tag_id, t.name FROM doc_tag_link l "
                        + "JOIN doc_file d ON d.id=l.doc_id JOIN doc_tag t ON t.id=l.tag_id WHERE d.company_id=? LIMIT ?",
                        rs -> {
                            nodes.add(node("doc-tag", rs.getInt("tag_id"), rs.getString("name")));
                            edges.add(new GraphEdge(key("doc", rs.getInt("doc_id")), key("doc-tag", rs.getInt("tag_id")), "doc-tag"));
                        }, companyId, slack);
            }

            return GraphAssembler.assemble(nodes, edges, limit);
        });
    }

    private static GraphNode node(String kind, int id, String label) {
        return GraphNode.of(kind, id, nz(label));
    }

    private static String key(String kind, int id) {
        return kind + ":" + id;
    }

    private static String nz(String s) { return s == null ? "" : s; }

    @FunctionalInterface
    private interface Row { void apply(ResultSet rs) throws SQLException; }

    private void query(String sql, Row row, Object... args) {
        try (PreparedStatement q = db.conn().prepareStatement(sql)) {
            bind(q, args);
            try (ResultSet rs = q.executeQuery()) {
                while (rs.next()) row.apply(rs);
            }
        } catch (SQLException e) { throw new Problema(Db.clean(e.getMessage())); }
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
}