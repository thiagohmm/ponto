package ponto.application.port.in.assist;

import ponto.domain.model.JustSuggestion;

public interface SuggestJustificationQuery {
    JustSuggestion execute(String text);
}
