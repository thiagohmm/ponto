package ponto.application.port.in.timesheet;

import ponto.domain.model.timesheet.Entry;
import java.time.LocalDate;
import java.time.LocalTime;

public interface RegisterEntryUseCase {
    record Command(LocalDate dia, LocalTime tin, LocalTime tout, String just,
                   boolean closeOpen, boolean confirmMidnight, boolean confirmOverlap) { }
    Entry execute(Command command);
}
