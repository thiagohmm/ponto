package ponto.application.usecase.timesheet;

import ponto.application.port.in.timesheet.RegisterEntryUseCase;
import ponto.application.port.out.ReadCachePort;
import ponto.application.port.out.TimesheetRepository;
import ponto.application.port.out.TransactionPort;
import ponto.domain.exception.Bad;
import ponto.domain.model.common.CacheDomain;
import ponto.domain.model.timesheet.Entry;

import java.util.List;
import java.util.function.IntSupplier;

public final class RegisterEntryInteractor implements RegisterEntryUseCase {
    private final TransactionPort tx;
    private final TimesheetRepository repo;
    private final ReadCachePort cache;
    private final IntSupplier companyId;

    public RegisterEntryInteractor(TransactionPort tx, TimesheetRepository repo,
                                   ReadCachePort cache, IntSupplier companyId) {
        this.tx = tx;
        this.repo = repo;
        this.cache = cache;
        this.companyId = companyId;
    }

    @Override
    public Entry execute(Command cmd) {
        Entry e = tx.execute(() -> {
            if (cmd.tin() == null && cmd.tout() == null && (cmd.just() == null || cmd.just().isBlank()))
                throw new Bad("nada digitado");
            List<Entry> same = repo.on(cmd.dia());
            List<Entry> open = same.stream().filter(x -> x.tin() != null && x.tout() == null).toList();
            if (cmd.closeOpen() && open.size() == 1 && cmd.tout() != null) {
                Entry o = open.getFirst();
                Entry done = new Entry(o.id(), o.dia(), o.tin(), cmd.tout(), o.just(), o.crea());
                TimesheetCalculations.assertOk(done, done.id(), cmd.confirmMidnight(), cmd.confirmOverlap(), repo::on);
                repo.update(done);
                return repo.byId(done.id());
            }
            String j = cmd.just() == null ? "" : cmd.just();
            Entry fresh = new Entry(0, cmd.dia(), cmd.tin(), cmd.tout(), j, "");
            TimesheetCalculations.assertOk(fresh, 0, cmd.confirmMidnight(), cmd.confirmOverlap(), repo::on);
            int id = repo.insert(cmd.dia(), fresh.tin(), fresh.tout(), j);
            return repo.byId(id);
        });
        cache.invalidate(companyId.getAsInt(), CacheDomain.TIMESHEET, CacheDomain.DIARIO);
        return e;
    }
}
