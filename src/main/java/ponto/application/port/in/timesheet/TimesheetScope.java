package ponto.application.port.in.timesheet;

/** Inbound ports for the timesheet (entries, days, bank, report) context. */
public interface TimesheetScope {
    RegisterEntryUseCase registerEntry();
    UpdateEntryUseCase updateEntry();
    DeleteEntryUseCase deleteEntry();
    DeleteDayUseCase deleteDay();
    SetDayFlagUseCase setDayFlag();
    InspectEntryUseCase inspectEntry();
    GetHomeQuery getHome();
    ListEntriesQuery listEntries();
    GetBankSnapshotQuery getBankSnapshot();
    GetDayDetailsQuery getDayDetails();
    GenerateReportQuery generateReport();
}
