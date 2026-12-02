package ponto.application.port.in.diario;

import java.time.LocalDate;
import java.util.Map;

public interface GetDailySnapshotQuery {
    Map<String, Object> execute(LocalDate dia);
}
