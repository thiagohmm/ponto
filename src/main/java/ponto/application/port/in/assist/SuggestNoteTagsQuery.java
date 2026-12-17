package ponto.application.port.in.assist;

import ponto.domain.model.notes.TagRef;
import java.util.List;

public interface SuggestNoteTagsQuery {
    List<Integer> execute(String title, String body, List<TagRef> tags);
}
