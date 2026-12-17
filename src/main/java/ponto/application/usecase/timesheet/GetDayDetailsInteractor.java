package ponto.application.usecase.timesheet;

import ponto.application.port.in.timesheet.GetDayDetailsQuery;
import ponto.application.port.out.TimesheetRepository;
import ponto.application.port.out.TransactionPort;
import ponto.domain.model.common.Dur;
import ponto.domain.model.common.Str;
import ponto.domain.model.company.Company;
import ponto.domain.model.timesheet.Entry;
import ponto.domain.model.timesheet.Holidays;
import ponto.domain.model.timesheet.TimesheetRules;

import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

public final class GetDayDetailsInteractor implements GetDayDetailsQuery {
    private final TransactionPort tx;
    private final TimesheetRepository repo;
    private final Holidays calendar;
    private final Supplier<Company> activeCompany;

    public GetDayDetailsInteractor(TransactionPort tx, TimesheetRepository repo,
                                   Holidays calendar, Supplier<Company> activeCompany) {
        this.tx = tx;
        this.repo = repo;
        this.calendar = calendar;
        this.activeCompany = activeCompany;
    }

    @Override public boolean falta(LocalDate d) { return tx.execute(() -> repo.flagOn(d, "falta")); }
    @Override public List<LocalDate> faltas() { return tx.execute(() -> repo.flags("falta", "%")); }
    @Override public boolean normal(LocalDate d) { return tx.execute(() -> repo.flagOn(d, "normal")); }
    @Override public List<LocalDate> normais() { return tx.execute(() -> repo.flags("normal", "%")); }
    @Override public String holiday(LocalDate d) { return tx.execute(() -> calendar.off(d)); }
    @Override public Holidays calendar() { return calendar; }

    @Override
    public String normalWarn(LocalDate d) {
        return tx.execute(() -> {
            if (repo.flagOn(d, "falta")) return "o dia também tem falta — a falta ganha";
            if (calendar.off(d).isEmpty()) return "o dia não é dia off (sem efeito)";
            return "batidas pagam a jornada (não somam banco)";
        });
    }

    @Override
    public String faltaWarn(LocalDate d) {
        return tx.execute(() -> {
            String off = calendar.off(d);
            if (!off.isEmpty()) return "dia off (" + off + ")   ·   a falta deduz a jornada";
            for (Entry e : repo.on(d)) if (e.closed()) return "o dia já tem batidas (a falta não muda o saldo)";
            return "";
        });
    }

    @Override
    public Map<String, Object> dayInfo(LocalDate dia) {
        return tx.execute(() -> {
            List<Entry> rows = repo.on(dia);
            long mins = 0;
            for (Entry e : rows) if (e.min() > 0) mins += e.min();
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("dia", Str.d(dia));
            m.put("diaIso", Str.iso(dia));
            m.put("d3", Str.d3(dia));
            m.put("off", calendar.off(dia));
            m.put("falta", repo.flagOn(dia, "falta"));
            m.put("normal", repo.flagOn(dia, "normal"));
            m.put("mins", mins);
            m.put("dur", Dur.hm(mins));
            m.put("hours", Dur.dec(mins));
            m.put("dailyMins", TimesheetRules.dailyMinutes(activeCompany.get()));
            m.put("entries", rows);
            return m;
        });
    }
}
