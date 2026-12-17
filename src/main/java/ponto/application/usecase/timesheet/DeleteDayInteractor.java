package ponto.application.usecase.timesheet;

import ponto.application.port.in.timesheet.DeleteDayUseCase;
import ponto.application.port.out.ReadCachePort;
import ponto.application.port.out.TimesheetRepository;
import ponto.application.port.out.TransactionPort;
import ponto.domain.model.common.CacheDomain;

import java.time.LocalDate;
import java.util.function.IntSupplier;

public final class DeleteDayInteractor implements DeleteDayUseCase {
    private final TransactionPort tx;
    private final TimesheetRepository repo;
    private final ReadCachePort cache;
    private final IntSupplier companyId;

    public DeleteDayInteractor(TransactionPort tx, TimesheetRepository repo,
                               ReadCachePort cache, IntSupplier companyId) {
        this.tx = tx;
        this.repo = repo;
        this.cache = cache;
        this.companyId = companyId;
    }

    @Override
    public int execute(LocalDate dia) {
        int n = tx.execute(() -> repo.deleteDay(dia));
        cache.invalidate(companyId.getAsInt(), CacheDomain.TIMESHEET, CacheDomain.DIARIO);
        return n;
    }
}
