package ponto.application.usecase.config;

import ponto.application.port.in.config.GetHealthQuery;
import ponto.application.port.out.DatabaseInfoPort;

public final class GetHealthInteractor implements GetHealthQuery {
    private final DatabaseInfoPort dbInfo;
    public GetHealthInteractor(DatabaseInfoPort dbInfo) { this.dbInfo = dbInfo; }
    @Override public boolean healthy() { return dbInfo.healthy(); }
}
