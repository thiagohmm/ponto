package ponto.domain.model.timesheet;

import java.util.List;

/** AI-suggested justification category and phrasing alternatives. */
public record JustSuggestion(String category, List<String> phrases) { }
