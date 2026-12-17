package ponto.bootstrap;

import ponto.adapter.out.persistence.Db;

import ponto.application.port.in.config.*;
import ponto.application.port.out.AttachmentRepository;
import ponto.application.port.out.CompanyRepository;
import ponto.application.port.out.ReadCachePort;
import ponto.application.port.out.TimesheetRepository;
import ponto.application.usecase.config.*;
import ponto.domain.model.timesheet.Holidays;

/** Composition root for the config & health context. */
final class ConfigWiring {

    private final GetConfigQuery getConfig;
    private final UpdateConfigUseCase updateConfig;
    private final GetHealthQuery getHealth;

    ConfigWiring(Db db, CompanyRepository companiesRepo, TimesheetRepository timesheetRepo,
                 AttachmentRepository attachments, Holidays calendar, ReadCachePort cache) {
        this.getConfig = new GetConfigInteractor(db, db, db, companiesRepo, timesheetRepo, attachments, calendar);
        this.updateConfig = new UpdateConfigInteractor(db, db, db, companiesRepo, cache, getConfig);
        this.getHealth = new GetHealthInteractor(db);
    }

    GetConfigQuery getConfig() { return getConfig; }
    UpdateConfigUseCase updateConfig() { return updateConfig; }
    GetHealthQuery getHealth() { return getHealth; }
}
