package ponto.application.port.out;

import ponto.domain.model.diario.DayDigest;
import ponto.domain.model.timesheet.Entry;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/** Outbound port for daily timeline aggregation and digest persistence. */
public interface DiarioRepository {
    Map<String, Object> snapshot(LocalDate dia, int dailyMins, boolean falta, boolean normal);
    List<Entry> entriesOf(LocalDate dia);
    String factsText(Map<String, Object> snap, List<Entry> entries);
    String hashFacts(String facts);
    DayDigest upsert(LocalDate dia, String summary, String facts, String model, String factsHash);
}
