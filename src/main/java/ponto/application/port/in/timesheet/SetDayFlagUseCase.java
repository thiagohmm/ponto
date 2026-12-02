package ponto.application.port.in.timesheet;

import java.time.LocalDate;

public interface SetDayFlagUseCase {
    void setFalta(LocalDate dia, boolean on);
    void setNormal(LocalDate dia, boolean on);
}
