package ponto.application.port.out;

import ponto.domain.model.alerts.AlertSettings;

/** Outbound port for the per-company alert thresholds (cfg table — no new table). */
public interface AlertSettingsRepository {
    AlertSettings load(int companyId);
    void save(int companyId, AlertSettings settings);
}