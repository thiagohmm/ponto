package ponto.application.usecase.assist;

import ponto.application.port.in.assist.SuggestJustificationQuery;
import ponto.application.port.out.AiAssistPort;
import ponto.domain.model.timesheet.JustCategory;
import ponto.domain.model.timesheet.JustSuggestion;
import java.util.List;

public final class SuggestJustificationInteractor implements SuggestJustificationQuery {
    private final AiAssistPort assist;
    public SuggestJustificationInteractor(AiAssistPort assist) { this.assist = assist; }
    @Override
    public JustSuggestion execute(String text) {
        JustSuggestion raw = assist.suggestJust(text);
        String cat = JustCategory.ofCode(raw.category()).map(JustCategory::code).orElse("outro");
        return new JustSuggestion(cat, raw.phrases() == null ? List.of() : raw.phrases());
    }
}
