package ponto.domain.model.diario;

import java.util.List;

/** Summary paragraph and bullet points produced by AI or deterministic fallback. */
public record DaySummary(String summary, List<String> bullets, boolean fromModel) { }
