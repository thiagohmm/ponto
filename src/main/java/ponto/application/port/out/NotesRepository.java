package ponto.application.port.out;

import ponto.domain.model.notes.Folder;
import ponto.domain.model.notes.Note;
import ponto.domain.model.notes.NoteRevision;
import ponto.domain.model.notes.NoteSearchHit;
import ponto.domain.model.notes.NoteTemplate;
import ponto.domain.model.notes.Tag;

import java.util.List;
import java.util.Map;

/** Outbound port for notes, folders, tags, revisions, templates, links and embeddings. */
public interface NotesRepository {
    List<Note> list(String q);
    Note byId(int id);
    Note byTitle(String title);
    Note create(String title, String body);
    Note create(String title, String body, Integer folderId);
    Note create(String title, String body, Integer folderId, List<Integer> tagIds);
    Note update(int id, String title, String body);
    Note update(int id, String title, String body, int revision);
    Note move(int id, Integer folderId);
    void delete(int id);
    Note setTags(int id, List<Integer> tagIds);
    Note addTag(int id, int tagId);
    List<Tag> tags();
    Tag createTag(String name, String color);
    Tag renameTag(int id, String name, String color);
    void deleteTag(int id);
    List<Folder> folders();
    Folder createFolder(String name, Integer parent);
    Folder renameFolder(int id, String name);
    Folder moveFolder(int id, Integer parent);
    void deleteFolder(int id);
    List<NoteRevision> revisions(int noteId);
    NoteRevision revision(int noteId, int revId);
    Note restoreRevision(int noteId, int revId, int revision);
    List<NoteTemplate> templates();
    NoteTemplate createTemplate(String name, String body);
    NoteTemplate updateTemplate(int id, String name, String body);
    void deleteTemplate(int id);
    List<Map<String, Object>> linksOut(int noteId);
    List<Map<String, Object>> linksIn(int noteId);
    void refreshEmbedding(Note note);
    void saveEmbedding(int noteId, List<Float> v, String model);
    void deleteEmbedding(int noteId);
    List<NoteSearchHit> searchEmbeddings(List<Float> query, int limit);
}
