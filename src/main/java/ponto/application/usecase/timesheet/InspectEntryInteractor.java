package ponto.application.usecase.timesheet;

import ponto.application.port.in.timesheet.InspectEntryUseCase;
import ponto.application.port.out.TimesheetRepository;
import ponto.application.port.out.TransactionPort;
import ponto.domain.model.timesheet.Entry;
import ponto.domain.model.timesheet.EntryWarn;

public final class InspectEntryInteractor implements InspectEntryUseCase {
    private final TransactionPort tx;
    private final TimesheetRepository repo;

    public InspectEntryInteractor(TransactionPort tx, TimesheetRepository repo) {
        this.tx = tx;
        this.repo = repo;
    }

    @Override
    public EntryWarn inspect(Entry entry, int skipId) {
        return tx.execute(() -> TimesheetCalculations.inspect(entry, skipId, repo::on));
    }
}
