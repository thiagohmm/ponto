package ponto.adapter.out.persistence;

import ponto.application.port.out.AttachmentRepository;

import ponto.domain.exception.Bad;
import ponto.domain.exception.NotFound;
import ponto.domain.exception.Problema;
import ponto.domain.exception.StorageFailure;

import ponto.domain.model.alerts.SyncFailure;
import ponto.domain.model.documents.DocFile;
import ponto.domain.model.documents.DocTag;
import ponto.domain.model.kanban.KanbanCardFile;
import ponto.domain.model.notes.NoteFile;
import ponto.application.port.out.DocumentRepository;
import ponto.application.port.out.ObjectStorePort;
import java.nio.file.Path;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/** Durable object operations. Database critical sections never include network calls. */
public final class Files implements AttachmentRepository, DocumentRepository {
    private static final String COLS = "id,note_id,name,key,size,ctype,crea";
    private static final String CARD_COLS = "id,card_id,name,key,size,ctype,crea";
    private static final String DOC_COLS = "id,name,key,size,ctype,crea";
    private final Db db;
    private final Object lock;
    private final ObjectStorePort s3;
    private final Object[] objects = java.util.stream.IntStream.range(0,64).mapToObj(i -> new Object()).toArray();
    private final ScheduledExecutorService worker = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "ponto-objects"); t.setDaemon(true); return t;
    });
    private volatile boolean started;
    private volatile boolean storageReady;
    private volatile long lastHealth;

    public Files(Db db, Object lock, ObjectStorePort s3) { this.db = db; this.lock = lock; this.s3 = s3; }

    public static long maxUpload() {
        String raw = System.getenv().getOrDefault("PONTO_UPLOAD_MIB", "20");
        try {
            int mib = Integer.parseInt(raw);
            if (mib < 1 || mib > 100) throw new NumberFormatException();
            return mib * 1024L * 1024;
        } catch (NumberFormatException e) { throw new Problema("PONTO_UPLOAD_MIB: use 1 a 100"); }
    }

    /** Documents have their own, usually larger, upload limit. */
    public static long maxDocUpload() {
        String raw = System.getenv().getOrDefault("PONTO_DOC_MIB", "50");
        try {
            int mib = Integer.parseInt(raw);
            if (mib < 1 || mib > 200) throw new NumberFormatException();
            return mib * 1024L * 1024;
        } catch (NumberFormatException e) { throw new Problema("PONTO_DOC_MIB: use 1 a 200"); }
    }

    public synchronized void start() {
        if (started) return;
        started = true;
        if (s3 != null) worker.execute(() -> {
            try { s3.ensureBucket(); }
            catch (Problema e) { System.err.println("storage initialization unavailable; attachments remain pending"); }
        });
        worker.scheduleWithFixedDelay(this::reconcile, 0, 30, TimeUnit.SECONDS);
    }

    public boolean storageUp() {
        if (s3 == null) return false;
        long now = System.nanoTime();
        if (lastHealth == 0 || now - lastHealth > TimeUnit.SECONDS.toNanos(10)) {
            storageReady = s3.up();
            lastHealth = now;
        }
        return storageReady;
    }

    public boolean configured() { return s3 != null; }

    public List<NoteFile> list(int companyId, int noteId) {
        return db.transaction(() -> rows(
                "SELECT " + COLS + " FROM note_file WHERE note_id=? AND note_id IN (SELECT id FROM note WHERE company_id=?) ORDER BY id",
                noteId, companyId));
    }

    /** Attachment names for many notes in a single query, keyed by note id. */
    public Map<Integer, List<String>> namesByNotes(int companyId, Collection<Integer> noteIds) {
        if (noteIds.isEmpty()) return Map.of();
        return db.transaction(() -> {
            String in = String.join(",", noteIds.stream().map(n -> "?").toList());
            try (var q = db.conn().prepareStatement("SELECT note_id, name FROM note_file WHERE note_id IN (" + in
                    + ") AND note_id IN (SELECT id FROM note WHERE company_id=?) ORDER BY id")) {
                int i = 1;
                for (Integer id : noteIds) q.setInt(i++, id);
                q.setInt(i, companyId);
                Map<Integer, List<String>> out = new LinkedHashMap<>();
                try (var rs = q.executeQuery()) {
                    while (rs.next()) {
                        String name = rs.getString("name");
                        out.computeIfAbsent(rs.getInt("note_id"), k -> new ArrayList<>()).add(name == null ? "" : name);
                    }
                }
                return out;
            } catch (SQLException e) { throw problem(e); }
        });
    }

    public Map<Integer, String> statesForNote(int companyId, int noteId) {
        return db.transaction(() -> states(
                "SELECT id, state FROM note_file WHERE note_id=? AND note_id IN (SELECT id FROM note WHERE company_id=?)", noteId, companyId));
    }

    public Map<Integer, String> statesForCard(int companyId, int cardId) {
        return db.transaction(() -> states(
                "SELECT id, state FROM kanban_card_file WHERE card_id=? AND card_id IN (SELECT id FROM kanban_card WHERE company_id=?)", cardId, companyId));
    }

    private void requireNoteInCompany(int companyId, int noteId) {
        requireParentInCompany(companyId, "SELECT 1 FROM note WHERE id=? AND company_id=?", "nota " + noteId, noteId);
    }

    private void requireNotesInCompany(int companyId, Collection<Integer> noteIds) {
        String in = String.join(",", noteIds.stream().map(n -> "?").toList());
        try (var q = db.conn().prepareStatement("SELECT count(*) FROM note WHERE id IN (" + in + ") AND company_id=?")) {
            int i = 1;
            for (Integer id : noteIds) q.setInt(i++, id);
            q.setInt(i, companyId);
            try (var rs = q.executeQuery()) {
                rs.next();
                if (rs.getInt(1) != noteIds.size()) throw new NotFound("nota não existe");
            }
        } catch (SQLException e) { throw problem(e); }
    }

    private void requireCardInCompany(int companyId, int cardId) {
        requireParentInCompany(companyId, "SELECT 1 FROM kanban_card WHERE id=? AND company_id=?", "cartão " + cardId, cardId);
    }

    private void requireParentInCompany(int companyId, String sql, String label, int id) {
        try (var q = db.conn().prepareStatement(sql)) {
            q.setInt(1, id);
            q.setInt(2, companyId);
            try (var rs = q.executeQuery()) {
                if (!rs.next()) throw new NotFound(label + " não existe");
            }
        } catch (SQLException e) { throw problem(e); }
    }

    private Map<Integer, String> states(String sql, int... ownerIds) {
        try (var q = db.conn().prepareStatement(sql)) {
            for (int i = 0; i < ownerIds.length; i++) q.setInt(i + 1, ownerIds[i]);
            Map<Integer, String> out = new LinkedHashMap<>();
            try (var rs = q.executeQuery()) {
                while (rs.next()) out.put(rs.getInt(1), rs.getString(2));
            }
            return out;
        } catch (SQLException e) { throw problem(e); }
    }

    public String state(int companyId, int id) {
        return db.transaction(() -> {
            try (var q = db.conn().prepareStatement("SELECT state FROM note_file WHERE id=? AND note_id IN (SELECT id FROM note WHERE company_id=?)")) {
                q.setInt(1, id); q.setInt(2, companyId);
                try (var rs = q.executeQuery()) {
                    if (!rs.next()) throw new NotFound("arquivo " + id + " não existe");
                    return rs.getString(1);
                }
            } catch (SQLException e) { throw problem(e); }
        });
    }

    public NoteFile add(int companyId, int noteId, String name, String ctype, byte[] data) {
        db.transaction(() -> { requireNoteInCompany(companyId, noteId); return null; });
        StagedUpload up = stage(name, ctype, data, "note-" + noteId + "/", maxUpload());
        int id;
        try {
            id = db.transaction(() -> {
                try (var q = db.conn().prepareStatement(
                        "INSERT INTO note_file(note_id,name,key,size,ctype,state) VALUES(?,?,?,?,?,'uploading')",
                        java.sql.Statement.RETURN_GENERATED_KEYS)) {
                    q.setInt(1, noteId); q.setString(2, up.filename()); q.setString(3, up.key());
                    q.setLong(4, up.size()); q.setString(5, up.ctype());
                    q.executeUpdate();
                    queue(up.key(), "PUT", up.staged().toString(), up.ctype());
                    try (var rs = q.getGeneratedKeys()) { return rs.next() ? rs.getInt(1) : 0; }
                } catch (SQLException e) { throw problem(e); }
            });
        } catch (RuntimeException e) { deleteStaged(up.staged().toString()); throw e; }
        process(up.key(), data);
        return must(companyId, id);
    }

    public List<KanbanCardFile> listForCard(int companyId, int cardId) {
        return db.transaction(() -> cardRows(
                "SELECT " + CARD_COLS + " FROM kanban_card_file WHERE card_id=? AND card_id IN (SELECT id FROM kanban_card WHERE company_id=?) ORDER BY id",
                cardId, companyId));
    }

    public String cardState(int companyId, int id) {
        return db.transaction(() -> {
            try (var q = db.conn().prepareStatement("SELECT state FROM kanban_card_file WHERE id=? AND card_id IN (SELECT id FROM kanban_card WHERE company_id=?)")) {
                q.setInt(1, id); q.setInt(2, companyId);
                try (var rs = q.executeQuery()) {
                    if (!rs.next()) throw new NotFound("arquivo " + id + " não existe");
                    return rs.getString(1);
                }
            } catch (SQLException e) { throw problem(e); }
        });
    }

    public KanbanCardFile addForCard(int companyId, int cardId, String name, String ctype, byte[] data) {
        StagedUpload up = stage(name, ctype, data, "kanban-" + cardId + "/", maxUpload());
        int id;
        try {
            id = db.transaction(() -> {
                try (var q = db.conn().prepareStatement(
                        "INSERT INTO kanban_card_file(card_id,name,key,size,ctype,state) VALUES(?,?,?,?,?,'uploading')",
                        java.sql.Statement.RETURN_GENERATED_KEYS)) {
                    q.setInt(1, cardId); q.setString(2, up.filename()); q.setString(3, up.key());
                    q.setLong(4, up.size()); q.setString(5, up.ctype());
                    q.executeUpdate();
                    queue(up.key(), "PUT", up.staged().toString(), up.ctype());
                    try (var rs = q.getGeneratedKeys()) { return rs.next() ? rs.getInt(1) : 0; }
                } catch (SQLException e) { throw problem(e); }
            });
        } catch (RuntimeException e) { deleteStaged(up.staged().toString()); throw e; }
        process(up.key(), data);
        return mustCardFile(companyId, id);
    }

    public NoteFile must(int companyId, int id) {
        return db.transaction(() -> {
            var rows = rows("SELECT " + COLS + " FROM note_file WHERE id=? AND note_id IN (SELECT id FROM note WHERE company_id=?)", id, companyId);
            if (rows.isEmpty()) throw new NotFound("arquivo " + id + " não existe");
            return rows.getFirst();
        });
    }

    public KanbanCardFile mustCardFile(int companyId, int id) {
        return db.transaction(() -> {
            var rows = cardRows("SELECT " + CARD_COLS + " FROM kanban_card_file WHERE id=? AND card_id IN (SELECT id FROM kanban_card WHERE company_id=?)", id, companyId);
            if (rows.isEmpty()) throw new NotFound("arquivo " + id + " não existe");
            return rows.getFirst();
        });
    }

    public byte[] download(int companyId, int id) {
        return db.transaction(() -> {
            NoteFile f = must(companyId, id);
            if (!state(companyId, id).equals("ready")) throw new StorageFailure("Upload pendente. Tente novamente em instantes.");
            return fetch(f.key(), f.size());
        });
    }

    public byte[] downloadCardFile(int companyId, int id) {
        return db.transaction(() -> {
            KanbanCardFile f = mustCardFile(companyId, id);
            if (!cardState(companyId, id).equals("ready")) throw new StorageFailure("Upload pendente. Tente novamente em instantes.");
            return fetch(f.key(), f.size());
        });
    }

    private byte[] fetch(String key, long size) {
        if (s3 == null) throw new StorageFailure("Armazenamento não configurado.");
        try {
            byte[] data = s3.get(key);
            if (data.length != size) throw new Problema("tamanho divergente");
            return data;
        } catch (Problema e) { throw new StorageFailure("Não foi possível baixar o arquivo. Tente novamente."); }
    }

    /** Metadata deletion and remote cleanup intent commit together. */
    public void remove(int companyId, int id) {
        db.transaction(() -> {
            NoteFile f = must(companyId, id);
            queueDelete(f.key());
            write("DELETE FROM note_file WHERE id=?", id);
            return null;
        });
        kick();
    }

    public void removeCardFile(int companyId, int id) {
        db.transaction(() -> {
            KanbanCardFile f = mustCardFile(companyId, id);
            queueDelete(f.key());
            write("DELETE FROM kanban_card_file WHERE id=?", id);
            return null;
        });
        kick();
    }

    /** Called inside the note-deletion transaction; the independent queue survives cascade. */
    public void scheduleNoteDeletion(int companyId, int noteId) {
        for (NoteFile f : list(companyId, noteId)) queueDelete(f.key());
    }

    /** Called inside the card-deletion transaction; the independent queue survives cascade. */
    public void scheduleCardDeletion(int companyId, int cardId) {
        for (KanbanCardFile f : listForCard(companyId, cardId)) queueDelete(f.key());
    }

    private record StagedUpload(String filename, String key, String ctype, long size, Path staged) { }

    private StagedUpload stage(String name, String ctype, byte[] data, String keyPrefix, long limit) {
        if (s3 == null) throw new StorageFailure("Armazenamento não configurado.");
        if (data.length == 0 || data.length > limit) throw new Bad("Arquivo vazio ou maior que o limite de upload.");
        String safe = name == null ? "file" : name.replace('\\', '/');
        safe = safe.substring(safe.lastIndexOf('/') + 1).replaceAll("[\\p{Cntrl}]", "");
        if (safe.isBlank()) safe = "file";
        String key = keyPrefix + UUID.randomUUID() + "-" + safe;
        try {
            Path dir = db.dataDir.resolve("uploads");
            java.nio.file.Files.createDirectories(dir);
            Path staged = java.nio.file.Files.createTempFile(dir, "upload-", ".bin");
            java.nio.file.Files.write(staged, data);
            return new StagedUpload(safe, key, ctype == null ? "" : ctype, data.length, staged);
        } catch (java.io.IOException e) { throw new Problema("Não foi possível preparar o upload."); }
    }

    private void queueDelete(String key) {
        String path = "";
        Job current = job(key);
        if (current != null) path = current.path();
        queue(key, "DELETE", path, "");
    }

    private void queue(String key, String operation, String path, String ctype) {
        try (var q = db.conn().prepareStatement("INSERT INTO object_job(key,operation,path,ctype) VALUES(?,?,?,?) "
                + "ON CONFLICT(key) DO UPDATE SET operation=excluded.operation,path=excluded.path,ctype=excluded.ctype,attempts=0,last_error=''")) {
            q.setString(1, key); q.setString(2, operation); q.setString(3, path); q.setString(4, ctype == null ? "" : ctype);
            q.executeUpdate();
        } catch (SQLException e) { throw problem(e); }
    }

    private record Job(String key, String operation, String path, String ctype, int attempts) { }

    private Job job(String key) {
        return db.transaction(() -> {
            try (var q = db.conn().prepareStatement("SELECT key,operation,path,ctype,attempts FROM object_job WHERE key=?")) {
                q.setString(1, key);
                try (var rs = q.executeQuery()) {
                    return rs.next() ? new Job(rs.getString(1),rs.getString(2),rs.getString(3),rs.getString(4),rs.getInt(5)) : null;
                }
            } catch (SQLException e) { throw problem(e); }
        });
    }

    private void process(String key) { process(key, null); }

    private void process(String key, byte[] inMemory) {
        synchronized (objects[(key.hashCode() & Integer.MAX_VALUE) % objects.length]) {
            Job job = job(key);
            if (job == null || job.attempts() >= 3 || s3 == null) return;
            try {
                if (job.operation().equals("PUT")) {
                    byte[] data = inMemory != null ? inMemory : java.nio.file.Files.readAllBytes(Path.of(job.path()));
                    s3.ensureBucket(); s3.put(key, data, job.ctype());
                } else s3.delete(key);
                db.transaction(() -> {
                    Job latest = job(key);
                    // A note/card may be deleted while its upload is in flight. Keep that DELETE queued.
                    if (latest != null && latest.operation().equals(job.operation())) {
                        write("UPDATE note_file SET state='ready' WHERE key=?", key);
                        write("UPDATE kanban_card_file SET state='ready' WHERE key=?", key);
                        write("UPDATE doc_file SET state='ready' WHERE key=?", key);
                        write("DELETE FROM object_job WHERE key=?", key);
                    }
                    return null;
                });
                deleteStaged(job.path());
            } catch (Exception e) {
                db.transaction(() -> {
                    Job latest = job(key);
                    if (latest != null && latest.operation().equals(job.operation())) {
                        write("UPDATE object_job SET attempts=attempts+1,last_error='armazenamento indisponível' WHERE key=?", key);
                        write("UPDATE note_file SET state='failed' WHERE key=?", key);
                        write("UPDATE kanban_card_file SET state='failed' WHERE key=?", key);
                        write("UPDATE doc_file SET state='failed' WHERE key=?", key);
                    }
                    return null;
                });
                System.err.println("object operation pending: " + job.operation() + " " + key);
                throw new StorageFailure("Arquivo pendente no armazenamento. A aplicação tentará novamente; não é necessário reenviar.");
            }
        }
    }

    /** Bounded retries; exhausted jobs stay visible and may be explicitly retried. */
    public void reconcile() {
        if (s3 == null) return;
        List<String> keys = new ArrayList<>();
        db.transaction(() -> {
            try (var q = db.conn().createStatement(); var rs = q.executeQuery("SELECT key FROM object_job WHERE attempts<3 ORDER BY key")) {
                while (rs.next()) keys.add(rs.getString(1));
            } catch (SQLException e) { System.err.println("object queue: " + e.getMessage()); return; }
        });
        for (String key : keys) {
            if (Thread.currentThread().isInterrupted()) break;
            try { process(key); } catch (StorageFailure ignored) { /* durable queue retains failures */ }
        }
    }

    public int pending() {
        return db.transaction(() -> {
            try (var q = db.conn().createStatement(); var rs = q.executeQuery("SELECT count(*) FROM object_job")) { return rs.next() ? rs.getInt(1) : 0; }
            catch (SQLException e) { throw problem(e); }
        });
    }

    /**
     * Files whose sync is not settled (state <> 'ready'), scoped to one company.
     * note_file/kanban_card_file have no company_id — the join with the parent
     * is the pattern already used across this class. The parent id lets the
     * alerts center route to the note or card the file belongs to.
     */
    @Override
    public List<SyncFailure> syncFailures(int companyId) {
        return db.transaction(() -> {
            String sql = "SELECT 'note' AS kind, f.id, f.note_id AS parent, f.name, f.state,"
                    + " COALESCE(j.last_error, '') AS err, f.crea"
                    + " FROM note_file f JOIN note n ON n.id = f.note_id"
                    + " LEFT JOIN object_job j ON j.key = f.key"
                    + " WHERE n.company_id = ? AND f.state <> 'ready'"
                    + " UNION ALL"
                    + " SELECT 'card', f.id, f.card_id, f.name, f.state, COALESCE(j.last_error, ''), f.crea"
                    + " FROM kanban_card_file f JOIN kanban_card c ON c.id = f.card_id"
                    + " LEFT JOIN object_job j ON j.key = f.key"
                    + " WHERE c.company_id = ? AND f.state <> 'ready'"
                    + " UNION ALL"
                    + " SELECT 'doc', f.id, f.id, f.name, f.state, COALESCE(j.last_error, ''), f.crea"
                    + " FROM doc_file f LEFT JOIN object_job j ON j.key = f.key"
                    + " WHERE f.company_id = ? AND f.state <> 'ready'";
            List<SyncFailure> out = new ArrayList<>();
            try (var q = db.conn().prepareStatement(sql)) {
                q.setInt(1, companyId);
                q.setInt(2, companyId);
                q.setInt(3, companyId);
                try (var rs = q.executeQuery()) {
                    while (rs.next()) {
                        out.add(new SyncFailure(rs.getString("kind"), rs.getInt("id"), rs.getInt("parent"),
                                rs.getString("name"), rs.getString("state"), rs.getString("err"), rs.getString("crea")));
                    }
                }
            } catch (SQLException e) { throw problem(e); }
            return out;
        });
    }

    public void retry() {
        db.transaction(() -> { write("UPDATE object_job SET attempts=0,last_error=''"); });
        kick();
    }

    public void kick() { if (!worker.isShutdown()) worker.execute(this::reconcile); }

    // ---- Documents (v15): same queue, staging and worker; keys under "doc/" ----

    public List<DocFile> listDocs(int companyId, String q, Integer tagId) {
        StringBuilder sql = new StringBuilder("SELECT " + DOC_COLS + " FROM doc_file WHERE company_id=?");
        List<Object> args = new ArrayList<>();
        args.add(companyId);
        if (q != null && !q.isBlank()) { sql.append(" AND lower(name) LIKE ?"); args.add("%" + q.trim().toLowerCase() + "%"); }
        if (tagId != null) { sql.append(" AND id IN (SELECT doc_id FROM doc_tag_link WHERE tag_id=?)"); args.add(tagId); }
        sql.append(" ORDER BY id DESC");
        String query = sql.toString();
        Object[] params = args.toArray();
        return db.transaction(() -> docRows(query, params));
    }

    public DocFile addDoc(int companyId, String name, String ctype, byte[] data) {
        StagedUpload up = stage(name, ctype, data, "doc/", maxDocUpload());
        int id;
        try {
            id = db.transaction(() -> {
                try (var q = db.conn().prepareStatement(
                        "INSERT INTO doc_file(company_id,name,key,size,ctype,state) VALUES(?,?,?,?,?,'uploading')",
                        java.sql.Statement.RETURN_GENERATED_KEYS)) {
                    q.setInt(1, companyId); q.setString(2, up.filename()); q.setString(3, up.key());
                    q.setLong(4, up.size()); q.setString(5, up.ctype());
                    q.executeUpdate();
                    queue(up.key(), "PUT", up.staged().toString(), up.ctype());
                    try (var rs = q.getGeneratedKeys()) { return rs.next() ? rs.getInt(1) : 0; }
                } catch (SQLException e) { throw problem(e); }
            });
        } catch (RuntimeException e) { deleteStaged(up.staged().toString()); throw e; }
        process(up.key(), data);
        return mustDoc(companyId, id);
    }

    public DocFile mustDoc(int companyId, int id) {
        return db.transaction(() -> {
            var rows = docRows("SELECT " + DOC_COLS + " FROM doc_file WHERE id=? AND company_id=?", id, companyId);
            if (rows.isEmpty()) throw new NotFound("documento " + id + " não existe");
            return rows.getFirst();
        });
    }

    public String docState(int companyId, int id) {
        return db.transaction(() -> {
            try (var q = db.conn().prepareStatement("SELECT state FROM doc_file WHERE id=? AND company_id=?")) {
                q.setInt(1, id); q.setInt(2, companyId);
                try (var rs = q.executeQuery()) {
                    if (!rs.next()) throw new NotFound("documento " + id + " não existe");
                    return rs.getString(1);
                }
            } catch (SQLException e) { throw problem(e); }
        });
    }

    public byte[] downloadDoc(int companyId, int id) {
        return db.transaction(() -> {
            DocFile f = mustDoc(companyId, id);
            if (!docState(companyId, id).equals("ready")) throw new StorageFailure("Upload pendente. Tente novamente em instantes.");
            return fetch(f.key(), f.size());
        });
    }

    public DocFile renameDoc(int companyId, int id, String name) {
        String raw = name == null ? "" : name.replace('\\', '/');
        String safe = raw.substring(raw.lastIndexOf('/') + 1).replaceAll("[\\p{Cntrl}]", "").trim();
        if (safe.isBlank()) throw new Bad("nome do documento obrigatório");
        db.transaction(() -> { mustDoc(companyId, id); write("UPDATE doc_file SET name=? WHERE id=? AND company_id=?", safe, id, companyId); return null; });
        return mustDoc(companyId, id);
    }

    /** Metadata deletion and remote cleanup intent commit together. */
    public void removeDoc(int companyId, int id) {
        db.transaction(() -> {
            DocFile f = mustDoc(companyId, id);
            queueDelete(f.key());
            write("DELETE FROM doc_file WHERE id=?", id);
            return null;
        });
        kick();
    }

    public List<DocTag> listDocTags(int companyId) {
        return db.transaction(() -> docTagRows("SELECT id,name,color,crea FROM doc_tag WHERE company_id=? ORDER BY lower(name), id", companyId));
    }

    public DocTag addDocTag(int companyId, String name, String color) {
        String n = docTagName(name);
        return db.transaction(() -> {
            requireDocTagNameFree(companyId, n, 0);
            try (var q = db.conn().prepareStatement("INSERT INTO doc_tag(company_id,name,color) VALUES(?,?,?)",
                    java.sql.Statement.RETURN_GENERATED_KEYS)) {
                q.setInt(1, companyId); q.setString(2, n); q.setString(3, color == null ? "" : color.trim());
                q.executeUpdate();
                try (var rs = q.getGeneratedKeys()) { return docTagById(rs.next() ? rs.getInt(1) : 0); }
            } catch (SQLException e) { throw problem(e); }
        });
    }

    public DocTag updateDocTag(int companyId, int id, String name, String color) {
        db.transaction(() -> {
            mustDocTag(companyId, id);
            if (name != null && !name.isBlank()) {
                String n = docTagName(name);
                requireDocTagNameFree(companyId, n, id);
                write("UPDATE doc_tag SET name=? WHERE id=? AND company_id=?", n, id, companyId);
            }
            if (color != null) write("UPDATE doc_tag SET color=? WHERE id=? AND company_id=?", color.trim(), id, companyId);
            return null;
        });
        return docTagById(id);
    }

    public void removeDocTag(int companyId, int id) {
        db.transaction(() -> {
            mustDocTag(companyId, id);
            write("DELETE FROM doc_tag WHERE id=? AND company_id=?", id, companyId);
            return null;
        });
    }

    public Map<Integer, String> docStates(int companyId, Collection<Integer> docIds) {
        if (docIds.isEmpty()) return Map.of();
        return db.transaction(() -> {
            String in = String.join(",", docIds.stream().map(n -> "?").toList());
            try (var q = db.conn().prepareStatement(
                    "SELECT id, state FROM doc_file WHERE company_id=? AND id IN (" + in + ")")) {
                int i = 1;
                q.setInt(i++, companyId);
                for (Integer id : docIds) q.setInt(i++, id);
                Map<Integer, String> out = new LinkedHashMap<>();
                try (var rs = q.executeQuery()) {
                    while (rs.next()) out.put(rs.getInt("id"), rs.getString("state"));
                }
                return out;
            } catch (SQLException e) { throw problem(e); }
        });
    }

    public Map<Integer, List<DocTag>> docTags(int companyId, Collection<Integer> docIds) {
        if (docIds.isEmpty()) return Map.of();
        return db.transaction(() -> {
            String in = String.join(",", docIds.stream().map(n -> "?").toList());
            try (var q = db.conn().prepareStatement(
                    "SELECT l.doc_id, t.id, t.name, t.color, t.crea FROM doc_tag_link l "
                    + "JOIN doc_tag t ON t.id=l.tag_id JOIN doc_file f ON f.id=l.doc_id "
                    + "WHERE f.company_id=? AND l.doc_id IN (" + in + ") ORDER BY lower(t.name)")) {
                int i = 1;
                q.setInt(i++, companyId);
                for (Integer id : docIds) q.setInt(i++, id);
                Map<Integer, List<DocTag>> out = new LinkedHashMap<>();
                try (var rs = q.executeQuery()) {
                    while (rs.next()) out.computeIfAbsent(rs.getInt("doc_id"), k -> new ArrayList<>()).add(mapDocTag(rs));
                }
                return out;
            } catch (SQLException e) { throw problem(e); }
        });
    }

    public DocFile setDocTags(int companyId, int docId, List<Integer> tagIds) {
        db.transaction(() -> {
            mustDoc(companyId, docId);
            java.util.TreeSet<Integer> ids = new java.util.TreeSet<>(tagIds == null ? java.util.List.of() : tagIds);
            for (int t : ids) mustDocTag(companyId, t);
            write("DELETE FROM doc_tag_link WHERE doc_id=?", docId);
            for (int t : ids) write("INSERT INTO doc_tag_link(doc_id,tag_id) VALUES(?,?) ON CONFLICT DO NOTHING", docId, t);
            return null;
        });
        return mustDoc(companyId, docId);
    }

    private DocTag docTagById(int id) {
        return db.transaction(() -> {
            var rows = docTagRows("SELECT id,name,color,crea FROM doc_tag WHERE id=?", id);
            if (rows.isEmpty()) throw new NotFound("tag " + id + " não existe");
            return rows.getFirst();
        });
    }

    private void mustDocTag(int companyId, int id) {
        if (docTagRows("SELECT id,name,color,crea FROM doc_tag WHERE id=? AND company_id=?", id, companyId).isEmpty())
            throw new NotFound("tag " + id + " não existe");
    }

    private void requireDocTagNameFree(int companyId, String name, int exceptId) {
        if (!docTagRows("SELECT id,name,color,crea FROM doc_tag WHERE company_id=? AND lower(name)=lower(?) AND id<>?", companyId, name, exceptId).isEmpty())
            throw new Bad("já existe uma tag com esse nome");
    }

    private static String docTagName(String name) {
        String n = name == null ? "" : name.replaceAll("[\\p{Cntrl}]", "").trim();
        if (n.isBlank()) throw new Bad("nome da tag obrigatório");
        return n.length() > 40 ? n.substring(0, 40) : n;
    }

    private List<DocFile> docRows(String sql, Object... args) {
        try (var q = db.conn().prepareStatement(sql)) {
            for (int i = 0; i < args.length; i++) q.setObject(i + 1, args[i]);
            try (var rs = q.executeQuery()) {
                List<DocFile> out = new ArrayList<>();
                while (rs.next()) out.add(mapDoc(rs));
                return out;
            }
        } catch (SQLException e) { throw problem(e); }
    }

    private List<DocTag> docTagRows(String sql, Object... args) {
        try (var q = db.conn().prepareStatement(sql)) {
            for (int i = 0; i < args.length; i++) q.setObject(i + 1, args[i]);
            try (var rs = q.executeQuery()) {
                List<DocTag> out = new ArrayList<>();
                while (rs.next()) out.add(mapDocTag(rs));
                return out;
            }
        } catch (SQLException e) { throw problem(e); }
    }

    private static DocFile mapDoc(ResultSet rs) throws SQLException {
        return new DocFile(rs.getInt("id"), rs.getString("name"), rs.getString("key"), rs.getLong("size"),
                rs.getString("ctype"), rs.getString("crea"));
    }

    private static DocTag mapDocTag(ResultSet rs) throws SQLException {
        return new DocTag(rs.getInt("id"), rs.getString("name"), rs.getString("color"), rs.getString("crea"));
    }

    private List<NoteFile> rows(String sql, int... ids) {
        try (var q = db.conn().prepareStatement(sql)) {
            for (int i = 0; i < ids.length; i++) q.setInt(i + 1, ids[i]);
            try (var rs = q.executeQuery()) {
                List<NoteFile> out = new ArrayList<>();
                while (rs.next()) out.add(map(rs));
                return out;
            }
        } catch (SQLException e) { throw problem(e); }
    }

    private List<KanbanCardFile> cardRows(String sql, int... ids) {
        try (var q = db.conn().prepareStatement(sql)) {
            for (int i = 0; i < ids.length; i++) q.setInt(i + 1, ids[i]);
            try (var rs = q.executeQuery()) {
                List<KanbanCardFile> out = new ArrayList<>();
                while (rs.next()) out.add(mapCard(rs));
                return out;
            }
        } catch (SQLException e) { throw problem(e); }
    }

    private void write(String sql, Object... values) {
        try (var q = db.conn().prepareStatement(sql)) {
            for (int i = 0; i < values.length; i++) q.setObject(i+1, values[i]);
            q.executeUpdate();
        } catch (SQLException e) { throw problem(e); }
    }

    private static NoteFile map(ResultSet rs) throws SQLException {
        return new NoteFile(rs.getInt("id"), rs.getInt("note_id"), rs.getString("name"), rs.getString("key"),
                rs.getLong("size"), rs.getString("ctype"), rs.getString("crea"));
    }

    private static KanbanCardFile mapCard(ResultSet rs) throws SQLException {
        return new KanbanCardFile(rs.getInt("id"), rs.getInt("card_id"), rs.getString("name"), rs.getString("key"),
                rs.getLong("size"), rs.getString("ctype"), rs.getString("crea"));
    }

    private static void deleteStaged(String path) {
        if (path == null || path.isBlank()) return;
        try { java.nio.file.Files.deleteIfExists(Path.of(path)); }
        catch (java.io.IOException e) { System.err.println("pending upload cleanup: " + path); }
    }

    private static Problema problem(SQLException e) { return new Problema(Db.clean(e.getMessage())); }
    @Override public void close() {
        worker.shutdownNow();
        try { worker.awaitTermination(5, TimeUnit.SECONDS); }
        catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }

    // ---- AttachmentRepository port bridge ----
    @Override public long maxUploadBytes() { return maxUpload(); }
    @Override public List<NoteFile> listNoteFiles(int companyId, int noteId) { return list(companyId, noteId); }
    @Override public NoteFile addNoteFile(int companyId, int noteId, String name, String contentType, byte[] data) { return add(companyId, noteId, name, contentType, data); }
    @Override public NoteFile mustNoteFile(int companyId, int id) { return must(companyId, id); }
    @Override public byte[] downloadNoteFile(int companyId, int id) { return download(companyId, id); }
    @Override public void removeNoteFile(int companyId, int id) { remove(companyId, id); }
    @Override public String noteFileState(int companyId, int id) { return state(companyId, id); }
    @Override public List<KanbanCardFile> listCardFiles(int companyId, int cardId) { return listForCard(companyId, cardId); }
    @Override public KanbanCardFile addCardFile(int companyId, int cardId, String name, String contentType, byte[] data) { return addForCard(companyId, cardId, name, contentType, data); }
    @Override public String cardFileState(int companyId, int id) { return cardState(companyId, id); }
    @Override public long maxDocUploadBytes() { return maxDocUpload(); }
}
