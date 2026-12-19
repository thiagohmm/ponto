package ponto.application.usecase.alerts;

import ponto.application.port.in.alerts.UpdateAlertSettingsUseCase;
import ponto.application.port.out.AlertSettingsRepository;
import ponto.domain.model.alerts.AlertSettings;

import java.util.function.IntSupplier;

public final class UpdateAlertSettingsInteractor implements UpdateAlertSettingsUseCase {
    private final AlertSettingsRepository repo;
    private final IntSupplier companyId;

    public UpdateAlertSettingsInteractor(AlertSettingsRepository repo, IntSupplier companyId) {
        this.repo = repo;
        this.companyId = companyId;
    }

    @Override
    public AlertSettings execute(int ticketDays, int cardStuckDays, int blockDays) {
        AlertSettings s = AlertSettings.of(ticketDays, cardStuckDays, blockDays);
        repo.save(companyId.getAsInt(), s);
        return s;
    }
}