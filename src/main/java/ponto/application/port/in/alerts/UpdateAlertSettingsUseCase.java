package ponto.application.port.in.alerts;

import ponto.domain.model.alerts.AlertSettings;

public interface UpdateAlertSettingsUseCase {
    AlertSettings execute(int ticketDays, int cardStuckDays, int blockDays);
}