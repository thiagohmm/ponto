package ponto.application.port.in.timesheet;

import ponto.domain.model.timesheet.Entry;
import ponto.domain.model.timesheet.EntryWarn;

public interface InspectEntryUseCase {
    EntryWarn inspect(Entry entry, int skipId);
}
