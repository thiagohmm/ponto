package ponto.application.port.out;

import ponto.domain.model.diario.DaySummary;
import ponto.domain.model.timesheet.JustSuggestion;
import ponto.domain.model.notes.TagRef;

import java.util.List;
import java.util.Map;

/** Outbound port for optional AI assistance (Ollama or test double). */
public interface AiAssistPort {
    String model();
    boolean enabled();
    Map<String, Object> status();
    List<Integer> suggestNoteTags(String title, String body, List<TagRef> tags);
    JustSuggestion suggestJust(String text);
    DaySummary summarizeDay(String factsPt);
}
