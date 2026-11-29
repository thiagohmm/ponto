package ponto.app;

import ponto.infra.Files;
import ponto.infra.Minio;
import ponto.infra.Db;
import ponto.model.KanbanCardFile;
import ponto.model.NoteFile;
import ponto.model.ObjectStore;

import java.util.Collection;
import java.util.List;
import java.util.Map;

/** Application API for note/kanban attachments (PG index + object store). */
public final class FilesApp implements AutoCloseable {
    private final Db db;
    private final Object lock;
    private Files files;
    private ObjectStore storage;

    FilesApp(Db db, Object lock) {
        this.db = db;
        this.lock = lock;
    }

    /** Share storage/worker across company scopes. */
    void adopt(FilesApp other) {
        synchronized (lock) {
            this.storage = other.storage;
            this.files = other.files;
        }
    }

    Files raw() {
        synchronized (lock) {
            if (storage == null) storage = Minio.env();
            if (files == null) files = new Files(db, lock, storage);
            return files;
        }
    }

    /** Test hook with an injected object store. */
    public Files raw(ObjectStore store) {
        synchronized (lock) {
            this.storage = store;
            this.files = new Files(db, lock, store);
            return files;
        }
    }

    public void start() { raw().start(); }
    public void close() { if (files != null) files.close(); }
    public void retry() { raw().retry(); }
    public boolean configured() { return raw().configured(); }
    public boolean storageUp() { return raw().storageUp(); }
    public int pending() { return raw().pending(); }
    public static long maxUpload() { return Files.maxUpload(); }

    public Map<Integer, List<String>> namesByNotes(int companyId, Collection<Integer> noteIds) {
        return raw().namesByNotes(companyId, noteIds);
    }
    public List<NoteFile> list(int companyId, int noteId) { return raw().list(companyId, noteId); }
    public Map<Integer, String> statesForNote(int companyId, int noteId) { return raw().statesForNote(companyId, noteId); }
    public NoteFile add(int companyId, int noteId, String name, String ctype, byte[] data) {
        return raw().add(companyId, noteId, name, ctype, data);
    }
    public NoteFile must(int companyId, int id) { return raw().must(companyId, id); }
    public byte[] download(int companyId, int id) { return raw().download(companyId, id); }
    public void remove(int companyId, int id) { raw().remove(companyId, id); }
    public String state(int companyId, int id) { return raw().state(companyId, id); }

    public List<KanbanCardFile> listForCard(int companyId, int cardId) { return raw().listForCard(companyId, cardId); }
    public Map<Integer, String> statesForCard(int companyId, int cardId) { return raw().statesForCard(companyId, cardId); }
    public KanbanCardFile addForCard(int companyId, int cardId, String name, String ctype, byte[] data) {
        return raw().addForCard(companyId, cardId, name, ctype, data);
    }
    public KanbanCardFile mustCardFile(int companyId, int id) { return raw().mustCardFile(companyId, id); }
    public byte[] downloadCardFile(int companyId, int id) { return raw().downloadCardFile(companyId, id); }
    public void removeCardFile(int companyId, int id) { raw().removeCardFile(companyId, id); }
    public String cardState(int companyId, int id) { return raw().cardState(companyId, id); }

    void scheduleNoteDeletion(int companyId, int noteId) { raw().scheduleNoteDeletion(companyId, noteId); }
    void scheduleCardDeletion(int companyId, int cardId) { raw().scheduleCardDeletion(companyId, cardId); }
    void kick() { raw().kick(); }
}
