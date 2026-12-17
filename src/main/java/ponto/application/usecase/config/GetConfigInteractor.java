package ponto.application.usecase.config;

import ponto.application.port.in.config.GetConfigQuery;
import ponto.application.port.out.*;
import ponto.domain.model.common.Str;
import ponto.domain.model.company.Company;
import ponto.domain.model.company.ConfigView;
import ponto.domain.model.timesheet.Holidays;
import ponto.domain.model.timesheet.TimesheetRules;
import ponto.domain.model.timesheet.TimesheetStats;

import java.nio.file.Path;
import java.util.function.Consumer;

public final class GetConfigInteractor implements GetConfigQuery {
    private final TransactionPort tx;
    private final ConfigStorePort cfg;
    private final DatabaseInfoPort dbInfo;
    private final CompanyRepository companies;
    private final TimesheetRepository timesheet;
    private final AttachmentRepository attachments;
    private final Holidays calendar;

    public GetConfigInteractor(TransactionPort tx, ConfigStorePort cfg, DatabaseInfoPort dbInfo,
                               CompanyRepository companies, TimesheetRepository timesheet,
                               AttachmentRepository attachments, Holidays calendar) {
        this.tx = tx;
        this.cfg = cfg;
        this.dbInfo = dbInfo;
        this.companies = companies;
        this.timesheet = timesheet;
        this.attachments = attachments;
        this.calendar = calendar;
    }

    @Override
    public ConfigView execute() {
        boolean storageReady = attachments.storageUp();
        Company c = companies.active();
        TimesheetStats st = tx.execute(timesheet::stats);
        return new ConfigView(
                who(), c.name(), c.id(), c.off(), c.daily(), TimesheetRules.dailyMinutes(c),
                TimesheetRules.maskDbUrl(dbInfo.url()), st.count(),
                Str.d(st.min()), Str.d(st.max()),
                System.getProperty("java.version"), dbInfo.version(),
                storageReady, attachments.pending(),
                attachments.maxUploadBytes() / (1024 * 1024),
                calendar.next(4));
    }

    @Override
    public String who() {
        String saved = cfg.get("who", "");
        if (!saved.isEmpty()) return saved;
        String env = System.getenv("PONTO_USER");
        return env == null ? "" : env;
    }

    @Override public String rawWho() { return cfg.get("who", ""); }
    @Override public String rawOff() { return tx.execute(() -> companies.active().off()); }
    @Override public String dbPath() { return tx.execute(() -> TimesheetRules.maskDbUrl(dbInfo.url())); }
    @Override public boolean asked() { return cfg.get("asked", "").equals("1"); }
    @Override public Path dataDir() { return dbInfo.storageDir(); }
    @Override public void registerOff() { registerOff(s -> { }); }
    @Override public void registerOff(Consumer<String> bad) {
        tx.executeVoid(() -> TimesheetRules.offDates(companies.active().off(), bad));
    }
}
