package ponto.application.usecase.diario;

import ponto.application.port.in.diario.GetDailySnapshotQuery;
import ponto.application.port.out.DiarioRepository;
import ponto.application.port.out.ReadCachePort;
import ponto.domain.model.common.CacheDomain;
import ponto.domain.model.common.Str;
import ponto.domain.model.common.Time;

import java.time.LocalDate;
import java.util.Map;
import java.util.function.IntSupplier;
import java.util.function.Predicate;

public final class GetDailySnapshotInteractor implements GetDailySnapshotQuery {
    private final DiarioRepository repo;
    private final ReadCachePort cache;
    private final IntSupplier companyId;
    private final IntSupplier dailyMins;
    private final Predicate<LocalDate> falta;
    private final Predicate<LocalDate> normal;

    public GetDailySnapshotInteractor(DiarioRepository repo, ReadCachePort cache, IntSupplier companyId,
                                      IntSupplier dailyMins, Predicate<LocalDate> falta, Predicate<LocalDate> normal) {
        this.repo = repo;
        this.cache = cache;
        this.companyId = companyId;
        this.dailyMins = dailyMins;
        this.falta = falta;
        this.normal = normal;
    }

    @Override
    public Map<String, Object> execute(LocalDate dia) {
        String key = "diario:" + Str.iso(dia) + ":" + Time.today();
        return cache.get(companyId.getAsInt(), CacheDomain.DIARIO, key,
                () -> repo.snapshot(dia, dailyMins.getAsInt(), falta.test(dia), normal.test(dia)));
    }
}
