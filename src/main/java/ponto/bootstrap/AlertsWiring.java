package ponto.bootstrap;

import ponto.adapter.out.persistence.Db;
import ponto.application.port.in.alerts.ListAlertsQuery;
import ponto.application.port.in.alerts.UpdateAlertSettingsUseCase;
import ponto.application.port.in.files.GetStorageStatusQuery;
import ponto.application.port.in.kanban.GetKanbanBoardQuery;
import ponto.application.port.in.tickets.ListTicketsQuery;
import ponto.application.port.in.timesheet.GetHomeQuery;
import ponto.application.port.out.AlertSettingsRepository;
import ponto.application.port.out.AttachmentRepository;
import ponto.application.usecase.alerts.ListAlertsInteractor;
import ponto.application.usecase.alerts.UpdateAlertSettingsInteractor;

/** Composition root for the alerts center context. */
final class AlertsWiring {

    private final ListAlertsQuery listAlerts;
    private final UpdateAlertSettingsUseCase updateAlertSettings;

    AlertsWiring(Db db, AttachmentRepository attachments, AlertSettingsRepository settingsRepo,
                 ListTicketsQuery tickets, GetKanbanBoardQuery kanban,
                 GetHomeQuery home, GetStorageStatusQuery storage) {
        this.listAlerts = new ListAlertsInteractor(tickets, kanban, home, storage,
                attachments, settingsRepo, db::company, ponto.domain.model.common.Time::today);
        this.updateAlertSettings = new UpdateAlertSettingsInteractor(settingsRepo, db::company);
    }

    ListAlertsQuery listAlerts() { return listAlerts; }
    UpdateAlertSettingsUseCase updateAlertSettings() { return updateAlertSettings; }
}