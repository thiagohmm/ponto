package ponto.domain.model.alerts;

import java.util.List;

/** JSON contract of GET /api/alerts. */
public record AlertsView(List<Alert> alerts, AlertSettings settings) {
    public AlertsView {
        alerts = alerts == null ? List.of() : List.copyOf(alerts);
        settings = settings == null ? AlertSettings.defaults() : settings;
    }
}