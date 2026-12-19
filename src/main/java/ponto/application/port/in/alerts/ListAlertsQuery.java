package ponto.application.port.in.alerts;

import ponto.domain.model.alerts.AlertsView;

public interface ListAlertsQuery {
    AlertsView execute();
}