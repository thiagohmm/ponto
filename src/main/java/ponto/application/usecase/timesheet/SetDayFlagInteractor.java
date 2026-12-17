package ponto.application.usecase.timesheet;

import ponto.application.port.in.timesheet.SetDayFlagUseCase;
import ponto.application.port.out.ReadCachePort;
import ponto.application.port.out.TimesheetRepository;
import ponto.application.port.out.TransactionPort;
import ponto.domain.model.common.CacheDomain;

import java.time.LocalDate;
import java.util.function.IntSupplier;

public final class SetDayFlagInteractor implements SetDayFlagUseCase {
    private final TransactionPort tx;
    private final TimesheetRepository repo;
    private final ReadCachePort cache;
    private final IntSupplier companyId;

    public SetDayFlagInteractor(TransactionPort tx, TimesheetRepository repo,
                                ReadCachePort cache, IntSupplier companyId) {
        this.tx = tx;
        this.repo = repo;
        this.cache = cache;
        this.companyId = companyId;
    }

    @Override
    public void setFalta(LocalDate dia, boolean on) {
        tx.executeVoid(() -> {
            if (on) repo.flagSet(dia, "falta");
            else repo.flagClear(dia, "falta");
        });
        cache.invalidate(companyId.getAsInt(), CacheDomain.TIMESHEET, CacheDomain.DIARIO);
    }

    @Override
    public void setNormal(LocalDate dia, boolean on) {
        tx.executeVoid(() -> {
            if (on) repo.flagSet(dia, "normal");
            else repo.flagClear(dia, "normal");
        });
        cache.invalidate(companyId.getAsInt(), CacheDomain.TIMESHEET, CacheDomain.DIARIO);
    }
}
