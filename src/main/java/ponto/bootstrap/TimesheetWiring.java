package ponto.bootstrap;

import ponto.adapter.out.persistence.Db;

import ponto.application.port.in.timesheet.*;
import ponto.application.port.out.ReadCachePort;
import ponto.application.port.out.TimesheetRepository;
import ponto.application.usecase.timesheet.*;
import ponto.domain.model.company.Company;
import ponto.domain.model.timesheet.Holidays;

import java.util.function.Supplier;

/** Composition root for the timesheet context (entries, days, bank, report). */
final class TimesheetWiring {

    private final RegisterEntryUseCase registerEntry;
    private final UpdateEntryUseCase updateEntry;
    private final DeleteEntryUseCase deleteEntry;
    private final DeleteDayUseCase deleteDay;
    private final SetDayFlagUseCase setDayFlag;
    private final InspectEntryUseCase inspectEntry;
    private final GetHomeQuery getHome;
    private final ListEntriesQuery listEntries;
    private final GetBankSnapshotQuery getBankSnapshot;
    private final GetDayDetailsQuery getDayDetails;
    private final GenerateReportQuery generateReport;

    TimesheetWiring(Db db, TimesheetRepository repo, ReadCachePort cache, Holidays calendar,
                    Supplier<Company> activeCompany, Supplier<String> who) {
        this.registerEntry = new RegisterEntryInteractor(db, repo, cache, db::company);
        this.updateEntry = new UpdateEntryInteractor(db, repo, cache, db::company);
        this.deleteEntry = new DeleteEntryInteractor(db, repo, cache, db::company);
        this.deleteDay = new DeleteDayInteractor(db, repo, cache, db::company);
        this.setDayFlag = new SetDayFlagInteractor(db, repo, cache, db::company);
        this.inspectEntry = new InspectEntryInteractor(db, repo);
        this.getBankSnapshot = new GetBankSnapshotInteractor(db, repo, cache, db::company, calendar, activeCompany);
        this.getHome = new GetHomeInteractor(db, repo, db, cache, calendar, activeCompany, who);
        this.listEntries = new ListEntriesInteractor(db, repo, cache, db::company, calendar, activeCompany);
        this.getDayDetails = new GetDayDetailsInteractor(db, repo, calendar, activeCompany);
        this.generateReport = new GenerateReportInteractor(db, repo, db, calendar, getBankSnapshot, activeCompany, who);
    }

    RegisterEntryUseCase registerEntry() { return registerEntry; }
    UpdateEntryUseCase updateEntry() { return updateEntry; }
    DeleteEntryUseCase deleteEntry() { return deleteEntry; }
    DeleteDayUseCase deleteDay() { return deleteDay; }
    SetDayFlagUseCase setDayFlag() { return setDayFlag; }
    InspectEntryUseCase inspectEntry() { return inspectEntry; }
    GetHomeQuery getHome() { return getHome; }
    ListEntriesQuery listEntries() { return listEntries; }
    GetBankSnapshotQuery getBankSnapshot() { return getBankSnapshot; }
    GetDayDetailsQuery getDayDetails() { return getDayDetails; }
    GenerateReportQuery generateReport() { return generateReport; }
}
