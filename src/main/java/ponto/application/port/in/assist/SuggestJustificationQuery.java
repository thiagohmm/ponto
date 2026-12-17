package ponto.application.port.in.assist;

import ponto.domain.model.timesheet.JustSuggestion;

public interface SuggestJustificationQuery {
    JustSuggestion execute(String text);
}
