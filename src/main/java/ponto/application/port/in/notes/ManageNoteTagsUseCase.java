package ponto.application.port.in.notes;

import ponto.domain.model.notes.Note;
import java.util.List;

public interface ManageNoteTagsUseCase {
    Note setTags(int id, List<Integer> tagIds);
    Note addTag(int id, int tagId);
}
