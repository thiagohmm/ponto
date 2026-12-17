package ponto.bootstrap;

import ponto.adapter.out.persistence.Db;

import ponto.application.port.in.diario.*;
import ponto.application.port.out.DiarioRepository;
import ponto.application.port.out.ReadCachePort;
import ponto.application.usecase.diario.*;
import ponto.application.port.out.AiAssistPort;

import java.time.LocalDate;
import java.util.function.IntSupplier;
import java.util.function.Predicate;

/** Composition root for the daily snapshot / digest context. */
final class DiarioWiring {

    private final GetDailySnapshotQuery getDailySnapshot;
    private final GenerateDailyDigestUseCase generateDailyDigest;

    DiarioWiring(Db db, DiarioRepository repo, ReadCachePort cache,
                 IntSupplier dailyMins, Predicate<LocalDate> falta, Predicate<LocalDate> normal,
                 AiAssistPort assist) {
        this.getDailySnapshot = new GetDailySnapshotInteractor(repo, cache, db::company, dailyMins, falta, normal);
        this.generateDailyDigest = new GenerateDailyDigestInteractor(repo, assist, cache, db::company, dailyMins, falta, normal);
    }

    GetDailySnapshotQuery getDailySnapshot() { return getDailySnapshot; }
    GenerateDailyDigestUseCase generateDailyDigest() { return generateDailyDigest; }
}
