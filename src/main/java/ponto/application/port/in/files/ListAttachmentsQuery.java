package ponto.application.port.in.files;

import ponto.domain.model.KanbanCardFile;
import ponto.domain.model.NoteFile;
import java.util.List;
import java.util.Map;

public interface ListAttachmentsQuery {
    Map<Integer, List<String>> noteFileNames(List<Integer> noteIds);
    List<NoteFile> listNoteFiles(int noteId);
    Map<Integer, String> noteFileStates(int noteId);
    NoteFile mustNoteFile(int id);
    String noteFileState(int id);
    List<KanbanCardFile> listCardFiles(int cardId);
    Map<Integer, String> cardFileStates(int cardId);
    KanbanCardFile mustCardFile(int id);
    String cardFileState(int id);
}
