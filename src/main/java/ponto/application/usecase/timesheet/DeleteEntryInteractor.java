package ponto.application.usecase.timesheet;

import ponto.application.port.in.timesheet.DeleteEntryUseCase;
import ponto.application.port.out.ReadCachePort;
import ponto.application.port.out.TimesheetRepository;
import ponto.application.port.out.TransactionPort;
import ponto.domain.model.common.CacheDomain;

import java.util.function.IntSupplier;

public final class DeleteEntryInteractor implements DeleteEntryUseCase {
    private final TransactionPort tx;
    private final TimesheetRepository repo;
    private final ReadCachePort cache;
    private final IntSupplier companyId;

    public DeleteEntryInteractor(TransactionPort tx, TimesheetRepository repo,
                                 ReadCachePort cache, IntSupplier companyId) {
        this.tx = tx;
        this.repo = repo;
        this.cache = cache;
        this.companyId = companyId;
    }

    @Override
    public void execute(int id) {
        tx.executeVoid(() -> repo.delete(id));
        cache.invalidate(companyId.getAsInt(), CacheDomain.TIMESHEET, CacheDomain.DIARIO);
    }
}
