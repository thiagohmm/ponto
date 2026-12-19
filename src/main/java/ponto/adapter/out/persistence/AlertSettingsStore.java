package ponto.adapter.out.persistence;

import ponto.application.port.out.AlertSettingsRepository;
import ponto.domain.model.alerts.AlertSettings;

/**
 * Alert thresholds live in the global cfg table, one key per company:
 * "alerts.ticketDays.{id}", "alerts.cardStuckDays.{id}", "alerts.blockDays.{id}".
 * No new table; the domain validates the range on save.
 */
public final class AlertSettingsStore implements AlertSettingsRepository {

    private final Db db;

    public AlertSettingsStore(Db db) { this.db = db; }

    @Override
    public AlertSettings load(int companyId) {
        AlertSettings d = AlertSettings.defaults();
        return new AlertSettings(
                parseInt(db.cfg("alerts.ticketDays." + companyId), d.ticketDays()),
                parseInt(db.cfg("alerts.cardStuckDays." + companyId), d.cardStuckDays()),
                parseInt(db.cfg("alerts.blockDays." + companyId), d.blockDays()));
    }

    @Override
    public void save(int companyId, AlertSettings settings) {
        AlertSettings s = AlertSettings.of(settings.ticketDays(), settings.cardStuckDays(), settings.blockDays());
        // One transaction for all three keys (setCfg joins it): a failure
        // mid-save rolls back instead of leaving mixed thresholds behind.
        db.transaction(() -> {
            db.setCfg("alerts.ticketDays." + companyId, String.valueOf(s.ticketDays()));
            db.setCfg("alerts.cardStuckDays." + companyId, String.valueOf(s.cardStuckDays()));
            db.setCfg("alerts.blockDays." + companyId, String.valueOf(s.blockDays()));
        });
    }

    /** Garbage (or out-of-range) falls back to the default instead of breaking the list. */
    private static int parseInt(String raw, int fallback) {
        try {
            int v = Integer.parseInt(raw.trim());
            return v >= 1 && v <= 365 ? v : fallback;
        } catch (RuntimeException e) { return fallback; }
    }
}