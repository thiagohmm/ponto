package ponto.application.usecase.assist;

import ponto.application.port.in.assist.SuggestNoteTagsQuery;
import ponto.application.port.out.AiAssistPort;
import ponto.domain.model.notes.TagRef;
import java.util.List;

public final class SuggestNoteTagsInteractor implements SuggestNoteTagsQuery {
    private final AiAssistPort assist;
    public SuggestNoteTagsInteractor(AiAssistPort assist) { this.assist = assist; }
    @Override
    public List<Integer> execute(String title, String body, List<TagRef> tags) {
        return assist.suggestNoteTags(title, body, tags);
    }
}
