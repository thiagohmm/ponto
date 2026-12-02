package ponto.application.port.in.timesheet;

import ponto.domain.model.Entry;
import ponto.domain.model.EntryWarn;

public interface InspectEntryUseCase {
    EntryWarn inspect(Entry entry, int skipId);
}
