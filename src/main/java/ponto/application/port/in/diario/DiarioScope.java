package ponto.application.port.in.diario;

/** Inbound ports for the daily snapshot / digest context. */
public interface DiarioScope {
    GetDailySnapshotQuery getDailySnapshot();
    GenerateDailyDigestUseCase generateDailyDigest();
}
