package ponto.application.usecase.timesheet;

import ponto.application.port.in.timesheet.UpdateEntryUseCase;
import ponto.application.port.out.ReadCachePort;
import ponto.application.port.out.TimesheetRepository;
import ponto.application.port.out.TransactionPort;
import ponto.domain.exception.Bad;
import ponto.domain.model.common.CacheDomain;
import ponto.domain.model.timesheet.Entry;

import java.util.function.IntSupplier;

public final class UpdateEntryInteractor implements UpdateEntryUseCase {
    private final TransactionPort tx;
    private final TimesheetRepository repo;
    private final ReadCachePort cache;
    private final IntSupplier companyId;

    public UpdateEntryInteractor(TransactionPort tx, TimesheetRepository repo,
                                 ReadCachePort cache, IntSupplier companyId) {
        this.tx = tx;
        this.repo = repo;
        this.cache = cache;
        this.companyId = companyId;
    }

    @Override
    public Entry execute(Command cmd) {
        Entry updated = tx.execute(() -> {
            Entry e = repo.byId(cmd.id());
            String j = cmd.just() == null ? "" : cmd.just();
            Entry now = new Entry(e.id(), cmd.dia(), cmd.tin(), cmd.tout(), j, e.crea());
            if (now.open() && now.just().isEmpty()) throw new Bad("linha incompleta precisa de justificativa");
            if (now.closed() && now.min() == 0) throw new Bad("entrada = saída");
            TimesheetCalculations.assertOk(now, now.id(), cmd.confirmMidnight(), cmd.confirmOverlap(), repo::on);
            if (cmd.tin() == null && cmd.tout() == null) repo.clearTimes(now);
            else repo.update(now);
            return repo.byId(cmd.id());
        });
        cache.invalidate(companyId.getAsInt(), CacheDomain.TIMESHEET, CacheDomain.DIARIO);
        return updated;
    }
}
