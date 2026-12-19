package ponto.application.port.in.alerts;

public interface AlertsScope {
    ListAlertsQuery listAlerts();
    UpdateAlertSettingsUseCase updateAlertSettings();
}