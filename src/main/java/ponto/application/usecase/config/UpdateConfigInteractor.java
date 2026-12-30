package ponto.application.usecase.config;

import ponto.application.port.in.config.GetConfigQuery;
import ponto.application.port.in.config.UpdateConfigUseCase;
import ponto.application.port.out.*;
import ponto.domain.model.common.CacheDomain;
import ponto.domain.model.company.Company;
import ponto.domain.model.company.ConfigView;
import ponto.domain.model.timesheet.TimesheetRules;

import java.util.function.Consumer;

public final class UpdateConfigInteractor implements UpdateConfigUseCase {
    private final TransactionPort tx;
    private final ConfigStorePort cfg;
    private final DatabaseInfoPort dbInfo;
    private final CompanyRepository companies;
    private final ReadCachePort cache;
    private final GetConfigQuery getConfig;

    public UpdateConfigInteractor(TransactionPort tx, ConfigStorePort cfg, DatabaseInfoPort dbInfo,
                                  CompanyRepository companies, ReadCachePort cache, GetConfigQuery getConfig) {
        this.tx = tx;
        this.cfg = cfg;
        this.dbInfo = dbInfo;
        this.companies = companies;
        this.cache = cache;
        this.getConfig = getConfig;
    }

    @Override
    public ConfigView execute(String who, String off, String daily, boolean vacuum, Consumer<String> bad) {
        tx.executeVoid(() -> {
            if (who != null) cfg.set("who", who.equals("-") ? "" : who);
            Company cur = companies.active();
            String nextOff = off == null ? null : (off.equals("-") ? "" : off);
            if (nextOff != null || daily != null) companies.update(cur.id(), cur.name(), nextOff, daily, null, null);
            if (nextOff != null) TimesheetRules.offDates(nextOff, bad);
            cfg.set("asked", "1");
        });
        if (vacuum) dbInfo.vacuum();
        cache.invalidateDomain(CacheDomain.COMPANY, CacheDomain.TIMESHEET, CacheDomain.DIARIO);
        return getConfig.execute();
    }

    @Override
    public void markAsked() {
        cfg.set("asked", "1");
    }
}
