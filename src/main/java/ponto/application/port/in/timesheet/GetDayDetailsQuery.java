package ponto.application.port.in.timesheet;

import ponto.domain.model.timesheet.Holidays;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

public interface GetDayDetailsQuery {
    boolean falta(LocalDate dia);
    List<LocalDate> faltas();
    boolean normal(LocalDate dia);
    List<LocalDate> normais();
    String normalWarn(LocalDate dia);
    String faltaWarn(LocalDate dia);
    String holiday(LocalDate dia);
    Holidays calendar();
    Map<String, Object> dayInfo(LocalDate dia);
}
