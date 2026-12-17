package ponto.application.port.in.notes;

import ponto.domain.model.notes.Note;
import java.util.List;

public interface CreateNoteUseCase {
    Note execute(String title, String body);
    Note execute(String title, String body, Integer folderId, List<Integer> tagIds);
}
