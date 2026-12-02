package ponto.application.port.in.timesheet;

import java.time.LocalDate;

public interface DeleteDayUseCase {
    int execute(LocalDate dia);
}
