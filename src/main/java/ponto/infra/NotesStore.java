package ponto.infra;

import ponto.Bad;
import ponto.Problema;

import ponto.model.*;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Markdown notes in the same PostgreSQL database, different table.
 * Shares Service's lock: the JDBC connection is not thread-safe.
 */
public final class NotesStore {

    private static final String COLS = "id, title, body, crea, upd, folder_id, revision";
    private static final String ORDER = " ORDER BY upd DESC, id DESC";
    private static final String FCOLS = "id, parent, name, crea";
    private static final String TCOLS = "id, name, color, crea";
    private static final String[] TAG_COLORS = {
        "#007aff", "#34c759", "#ff9f0a", "#ff3b30",
        "#af52de", "#5856d6", "#ff2d55", "#64d2ff"
    };

    private final Db db;
    private final Object lock;

    public NotesStore(Db db, Object lock) { this.db = db; this.lock = lock; }

    private int cid() { return db.company(); }

    /**
     * List notes of the active company. Empty {@code q} returns all.
     * Non-empty {@code q}: every whitespace-separated word must appear in the
     * note haystack (title, body, tag names, attachment names), case/accent
     * insensitive — same rule as the web client matcher. Filtering runs in SQL.
     */
    public List<Note> list(String q) {
        return db.transaction(() -> {
            int c = cid();
            String needle = q == null ? "" : q.trim();
            if (needle.isEmpty())
                return attachTags(rows("SELECT " + COLS + " FROM note WHERE company_id = ?" + ORDER, c));

            // Folded haystack computed once per note in a CTE (instead of per search term).
            String cte = """
                    WITH hay AS (
                      SELECT n.id, n.title, n.body, n.crea, n.upd, n.folder_id, n.revision,
                        translate(lower(
                          coalesce(n.title,'') || ' ' || coalesce(n.body,'') || ' ' ||
                          coalesce((SELECT string_agg(t.name, ' ') FROM note_tag nt
                                    JOIN tag t ON t.id = nt.tag_id WHERE nt.note_id = n.id), '') || ' ' ||
                          coalesce((SELECT string_agg(f.name, ' ') FROM note_file f
                                    WHERE f.note_id = n.id), '')
                        ), 'áàâãäéèêëíìîïóòôõöúùûüçñ', 'aaaaaeeeeiiiiooooouuuucn') AS txt
                      FROM note n WHERE n.company_id = ?
                    )
                    SELECT id, title, body, crea, upd, folder_id, revision FROM hay WHERE true""";

            StringBuilder sql = new StringBuilder(cte);
            List<Object> args = new ArrayList<>();
            args.add(c);
            for (String w : needle.split("\\s+")) {
                String term = fold(w);
                if (term.isEmpty()) continue;
                sql.append(" AND txt LIKE ?");
                args.add("%" + term + "%");
            }
            sql.append(" ORDER BY upd DESC, id DESC");
            return attachTags(rows(sql.toString(), args.toArray()));
        });
    }

    /** Lowercase and strip diacritics so "ação" matches "acao". */
    static String fold(String s) {
        return java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFD)
            .replaceAll("[\\u0300-\\u036f]", "").toLowerCase();
    }



    public Note byId(int id) {
        return db.transaction(() -> {
            List<Note> r = attachTags(rows("SELECT " + COLS + " FROM note WHERE id = ? AND company_id = ?",
                                          id, cid()));
            if (r.isEmpty()) throw new ponto.NotFound("nota " + id + " não existe");
            return r.getFirst();
        });
    }

    /** First note whose title matches, case-insensitive; null if none. */
    public Note byTitle(String title) {
        return db.transaction(() -> {
            if (title == null || title.isBlank()) return null;
            List<Note> r = attachTags(rows("SELECT " + COLS + " FROM note WHERE company_id = ?"
                                + " AND lower(title) = lower(?)" + ORDER + " LIMIT 1",
                                cid(), title.trim()));
            return r.isEmpty() ? null : r.getFirst();
        });
    }

    public Note create(String title, String body) { return create(title, body, null, null); }

    public Note create(String title, String body, Integer folderId) {
        return create(title, body, folderId, null);
    }

    public Note create(String title, String body, Integer folderId, List<Integer> tagIds) {
        return db.transaction(() -> {
            return db.transaction(() -> {
            Integer fid = folder(folderId);
            if (fid != null) mustFolder(fid);
            int id = insert("INSERT INTO note(title, body, folder_id, company_id) VALUES(?,?,?,?)",
                            nz(title), nz(body), fid, cid());
            putTags(id, tagIds);
            return must(id);
                    });
        });
    }

    public Note update(int id, String title, String body) {
        return db.transaction(() -> { return update(id, title, body, must(id).revision()); });
    }

    public Note update(int id, String title, String body, int revision) {
        return db.transaction(() -> {
            must(id);
            int changed = write("UPDATE note SET title=?, body=?, revision=revision+1,"
                  + " upd=to_char(now(), 'YYYY-MM-DD HH24:MI:SS.MS') WHERE id=? AND company_id=? AND revision=?",
                  nz(title), nz(body), id, cid(), revision);
            if (changed == 0) throw new ponto.Conflict("Esta nota foi alterada em outro acesso. Copie seu texto e reabra a nota para comparar.");
            return must(id);
        });
    }

    public Note move(int id, Integer folderId) {
        return db.transaction(() -> {
            must(id);
            Integer fid = folder(folderId);
            if (fid != null) mustFolder(fid);
            write("UPDATE note SET folder_id=? WHERE id=? AND company_id=?", fid, id, cid());
            return must(id);
        });
    }

    public void delete(int id) {
        db.transaction(() -> {
            db.transaction(() -> {
            must(id);
            write("DELETE FROM note_tag WHERE note_id=?", id);
            int n = write("DELETE FROM note WHERE id=? AND company_id=?", id, cid());
            if (n == 0) throw new ponto.NotFound("nota " + id + " não existe");

            return null;
            });
        });
    }

    public Note setTags(int id, List<Integer> tagIds) {
        return db.transaction(() -> {
            return db.transaction(() -> {
            must(id);
            write("DELETE FROM note_tag WHERE note_id=?", id);
            putTags(id, tagIds);
            return must(id);
                    });
        });
    }

    public Note addTag(int id, int tagId) {
        return db.transaction(() -> {
            must(id);
            mustTag(tagId);
            write("INSERT INTO note_tag(note_id, tag_id) VALUES(?,?) ON CONFLICT DO NOTHING", id, tagId);
            return must(id);
        });
    }

    public List<Tag> tags() {
        return db.transaction(() -> {
            return tags("SELECT " + TCOLS + " FROM tag WHERE company_id = ? ORDER BY lower(name), id", cid());
        });
    }

    public Tag createTag(String name, String color) {
        return db.transaction(() -> {
            String n = name == null ? "" : name.trim();
            if (n.isEmpty()) n = "Tag";
            List<Tag> same = tags("SELECT " + TCOLS + " FROM tag WHERE company_id = ? AND lower(name) = lower(?)",
                                 cid(), n);
            if (!same.isEmpty()) return same.getFirst();
            String c = colorOf(color);
            int id = insert("INSERT INTO tag(name, color, company_id) VALUES(?,?,?)", n, c, cid());
            return mustTag(id);
        });
    }

    public Tag renameTag(int id, String name, String color) {
        return db.transaction(() -> {
            Tag cur = mustTag(id);
            String n = name == null ? cur.name() : name.trim();
            if (n.isEmpty()) throw new Bad("nome da tag obrigatório");
            String c = color == null || color.isBlank() ? cur.color() : colorOf(color);
            write("UPDATE tag SET name=?, color=? WHERE id=? AND company_id=?", n, c, id, cid());
            return mustTag(id);
        });
    }

    public void deleteTag(int id) {
        db.transaction(() -> {
            db.transaction(() -> {
            mustTag(id);
            write("DELETE FROM note_tag WHERE tag_id=?", id);
            write("DELETE FROM tag WHERE id=? AND company_id=?", id, cid());

            return null;
            });
        });
    }

    public List<Folder> folders() {
        return db.transaction(() -> {
            return folders("SELECT " + FCOLS + " FROM folder WHERE company_id = ? ORDER BY lower(name), id", cid());
        });
    }

    public Folder createFolder(String name, Integer parent) {
        return db.transaction(() -> {
            Integer p = folder(parent);
            if (p != null) mustFolder(p);
            String n = name == null ? "" : name.trim();
            if (n.isEmpty()) n = "Pasta";
            int id = insert("INSERT INTO folder(parent, name, company_id) VALUES(?,?,?)", p, n, cid());
            return mustFolder(id);
        });
    }

    public Folder renameFolder(int id, String name) {
        return db.transaction(() -> {
            mustFolder(id);
            String n = name == null ? "" : name.trim();
            if (n.isEmpty()) throw new Bad("nome da pasta obrigatório");
            write("UPDATE folder SET name=? WHERE id=? AND company_id=?", n, id, cid());
            return mustFolder(id);
        });
    }

    public Folder moveFolder(int id, Integer parent) {
        return db.transaction(() -> {
            mustFolder(id);
            Integer p = folder(parent);
            if (p != null) {
                if (p == id) throw new Bad("pasta dentro de si mesma");
                mustFolder(p);
                Integer walk = p;
                while (walk != null) {
                    if (walk == id) throw new Bad("pasta dentro de si mesma");
                    walk = mustFolder(walk).parent();
                }
            }
            write("UPDATE folder SET parent=? WHERE id=? AND company_id=?", p, id, cid());
            return mustFolder(id);
        });
    }

    /** Notes and child folders go to the parent (or the root). */
    public void deleteFolder(int id) {
        db.transaction(() -> {
            db.transaction(() -> {
            Folder f = mustFolder(id);
            write("UPDATE note SET folder_id=? WHERE folder_id=? AND company_id=?", f.parent(), id, cid());
            write("UPDATE folder SET parent=? WHERE parent=? AND company_id=?", f.parent(), id, cid());
            write("DELETE FROM folder WHERE id=? AND company_id=?", id, cid());

            return null;
            });
        });
    }

    private Note must(int id) {
        List<Note> r = attachTags(rows("SELECT " + COLS + " FROM note WHERE id = ? AND company_id = ?",
                                      id, cid()));
        if (r.isEmpty()) throw new ponto.NotFound("nota " + id + " não existe");
        return r.getFirst();
    }

    private Tag mustTag(int id) {
        List<Tag> r = tags("SELECT " + TCOLS + " FROM tag WHERE id = ? AND company_id = ?", id, cid());
        if (r.isEmpty()) throw new ponto.NotFound("tag " + id + " não existe");
        return r.getFirst();
    }

    private void putTags(int noteId, List<Integer> tagIds) {
        if (tagIds == null) return;
        for (Integer t : tagIds) {
            if (t == null || t <= 0) continue;
            mustTag(t);
            write("INSERT INTO note_tag(note_id, tag_id) VALUES(?,?) ON CONFLICT DO NOTHING", noteId, t);
        }
    }

    private String colorOf(String color) {
        if (color != null && color.matches("#[0-9A-Fa-f]{6}")) return color.toLowerCase();
        int n = 0;
        try (var q = prepQuery("SELECT COUNT(*) FROM tag WHERE company_id = ?")) {
            q.setInt(1, cid());
            try (var rs = q.executeQuery()) { if (rs.next()) n = rs.getInt(1); }
        } catch (SQLException e) { throw new Problema(clean(e)); }
        return TAG_COLORS[n % TAG_COLORS.length];
    }

    private Folder mustFolder(int id) {
        List<Folder> r = folders("SELECT " + FCOLS + " FROM folder WHERE id = ? AND company_id = ?", id, cid());
        if (r.isEmpty()) throw new ponto.NotFound("pasta " + id + " não existe");
        return r.getFirst();
    }

    private static Integer folder(Integer id) {
        if (id == null || id <= 0) return null;
        return id;
    }

    private List<Note> rows(String sql, Object... args) {
        try (var q = prepQuery(sql)) {
            bind(q, args);
            try (var rs = q.executeQuery()) {
                List<Note> out = new ArrayList<>();
                while (rs.next()) out.add(map(rs));
                return out;
            }
        } catch (SQLException e) { throw new Problema(clean(e)); }
    }

    private List<Note> attachTags(List<Note> notes) {
        if (notes.isEmpty()) return notes;
        Map<Integer, List<Integer>> by = new LinkedHashMap<>();
        for (Note n : notes) by.put(n.id(), new ArrayList<>());
        String in = String.join(",", notes.stream().map(n -> "?").toList());
        try (var q = prepQuery("SELECT note_id, tag_id FROM note_tag WHERE note_id IN (" + in + ") ORDER BY tag_id")) {
            int i = 1;
            for (Note n : notes) q.setInt(i++, n.id());
            try (var rs = q.executeQuery()) {
                while (rs.next()) {
                    List<Integer> ids = by.get(rs.getInt("note_id"));
                    if (ids != null) ids.add(rs.getInt("tag_id"));
                }
            }
        } catch (SQLException e) { throw new Problema(clean(e)); }
        List<Note> out = new ArrayList<>(notes.size());
        for (Note n : notes)
            out.add(new Note(n.id(), n.title(), n.body(), n.crea(), n.upd(), n.folderId(),
                             List.copyOf(by.get(n.id())), n.revision()));
        return out;
    }

    private List<Tag> tags(String sql, Object... args) {
        try (var q = prepQuery(sql)) {
            bind(q, args);
            try (var rs = q.executeQuery()) {
                List<Tag> out = new ArrayList<>();
                while (rs.next())
                    out.add(new Tag(rs.getInt("id"), nz(rs.getString("name")),
                                    nz(rs.getString("color")), nz(rs.getString("crea"))));
                return out;
            }
        } catch (SQLException e) { throw new Problema(clean(e)); }
    }

    private List<Folder> folders(String sql, Object... args) {
        try (var q = prepQuery(sql)) {
            bind(q, args);
            try (var rs = q.executeQuery()) {
                List<Folder> out = new ArrayList<>();
                while (rs.next()) {
                    int p = rs.getInt("parent");
                    out.add(new Folder(rs.getInt("id"), rs.wasNull() ? null : p,
                                       nz(rs.getString("name")), nz(rs.getString("crea"))));
                }
                return out;
            }
        } catch (SQLException e) { throw new Problema(clean(e)); }
    }

    private int write(String sql, Object... args) {
        try (var q = prepQuery(sql)) {
            bind(q, args);
            return q.executeUpdate();
        } catch (SQLException e) { throw new Problema(clean(e)); }
    }

    private int insert(String sql, Object... args) {
        try (var q = prepInsert(sql)) {
            bind(q, args);
            q.executeUpdate();
            try (var ks = q.getGeneratedKeys()) { return ks.next() ? ks.getInt(1) : 0; }
        } catch (SQLException e) { throw new Problema(clean(e)); }
    }

    private PreparedStatement prepQuery(String sql) throws SQLException {
        return db.conn().prepareStatement(sql);
    }

    private PreparedStatement prepInsert(String sql) throws SQLException {
        return db.conn().prepareStatement(sql, Statement.RETURN_GENERATED_KEYS);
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

    private static Note map(ResultSet rs) throws SQLException {
        int f = rs.getInt("folder_id");
        Integer folderId = rs.wasNull() ? null : f;
        return new Note(rs.getInt("id"), nz(rs.getString("title")), nz(rs.getString("body")),
                        nz(rs.getString("crea")), nz(rs.getString("upd")), folderId, List.of(), rs.getInt("revision"));
    }

    private static String nz(String s) { return s == null ? "" : s; }

    private static String clean(SQLException e) { return Db.clean(e.getMessage()); }
}
