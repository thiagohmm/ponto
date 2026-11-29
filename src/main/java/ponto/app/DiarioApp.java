package ponto.app;

import ponto.infra.Assist;
import ponto.infra.Db;
import ponto.infra.Diario;
import ponto.infra.Repo;
import ponto.model.Holidays;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.function.IntSupplier;
import java.util.function.Predicate;

/**
 * Day digest: aggregate snapshot + AI/fallback summary.
 *
 * The flow is three separate phases on purpose (analysis A1):
 * <ol>
 *   <li><b>Capture</b> — snapshot + facts text, inside a short read transaction;</li>
 *   <li><b>Summarize</b> — AI call with no transaction and no lock held, so a
 *       slow model never blocks punch registration;</li>
 *   <li><b>Persist</b> — upsert of the digest, carrying the hash of the facts
 *       it was computed from, so a later edit to the day is detectable.</li>
 * </ol>
 */
public final class DiarioApp {
    private final Db db;
    private final Object lock;
    private final Repo repo;
    private final Holidays calendar;
    private final IntSupplier dailyMins;
    private final Predicate<LocalDate> falta;
    private final Predicate<LocalDate> normal;

    DiarioApp(Db db, Object lock, Repo repo, Holidays calendar,
              IntSupplier dailyMins, Predicate<LocalDate> falta, Predicate<LocalDate> normal) {
        this.db = db;
        this.lock = lock;
        this.repo = repo;
        this.calendar = calendar;
        this.dailyMins = dailyMins;
        this.falta = falta;
        this.normal = normal;
    }

    private Diario diario() { return new Diario(db, lock, repo, calendar); }

    public Map<String, Object> snapshot(LocalDate dia) {
        return diario().snapshot(dia, dailyMins.getAsInt(), falta.test(dia), normal.test(dia));
    }

    public DigestView gerarResumo(LocalDate dia, Assist assist) {
        Diario d = diario();

        // Phase 1 — capture. Read transaction; returns before the AI call.
        Map<String, Object> snap = d.snapshot(dia, dailyMins.getAsInt(), falta.test(dia), normal.test(dia));
        List<ponto.model.Entry> entries = d.entriesOf(dia);
        String facts = d.factsText(snap, entries);
        String factsHash = Diario.hash(facts);

        // Phase 2 — summarize. No transaction, no lock: slow Ollama never
        // blocks punches.
        Assist helper = assist == null ? Assist.env() : assist;
        Assist.DaySummary s = helper.summarizeDay(facts);
        StringBuilder body = new StringBuilder(s.summary() == null ? "" : s.summary().trim());
        if (s.bullets() != null) {
            for (String b : s.bullets()) {
                if (b == null || b.isBlank()) continue;
                body.append("\n- ").append(b.trim());
            }
        }
        String model = s.fromModel() ? helper.model() : "fallback";

        // Phase 3 — persist, with the hash of the facts this summary was
        // computed from, so the digest can be detected as stale later.
        Diario.Digest dig = d.upsert(dia, body.toString().trim(), facts, model, factsHash);
        return new DigestView(dig.diaIso(), dig.summary(), dig.facts(), dig.model(), dig.crea(), dig.upd());
    }
}
