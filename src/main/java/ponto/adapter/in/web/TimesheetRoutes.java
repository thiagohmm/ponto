package ponto.adapter.in.web;

import static ponto.adapter.in.web.TextUtil.nz;
import static ponto.adapter.in.web.TextUtil.isBlank;

import ponto.application.port.in.CompanyScope;
import ponto.application.port.in.timesheet.RegisterEntryUseCase;
import ponto.application.port.in.timesheet.UpdateEntryUseCase;
import ponto.domain.exception.Bad;
import ponto.domain.exception.Problema;
import ponto.domain.model.common.Str;
import ponto.domain.model.common.Time;
import ponto.domain.model.timesheet.EntriesPage;
import ponto.domain.model.timesheet.Entry;
import ponto.domain.model.timesheet.EntryTotals;
import ponto.domain.model.timesheet.Period;
import ponto.domain.model.timesheet.Report;
import ponto.domain.model.timesheet.TimesheetRules;
import ponto.Ver;
import io.javalin.Javalin;
import io.javalin.http.Context;
import io.javalin.http.HttpStatus;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.YearMonth;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/** HTTP adapter for the timesheet context: home, entries, days, bank and report export. */
final class TimesheetRoutes {
    private final Function<Context, CompanyScope> service;

    TimesheetRoutes(Function<Context, CompanyScope> service) { this.service = service; }

    void register(Javalin app) {
        app.get("/api/home", this::home);
        app.get("/api/entries", this::list);
        app.get("/api/entries/{id}", this::one);
        app.post("/api/entries", this::create);
        app.put("/api/entries/{id}", this::update);
        app.delete("/api/entries/{id}", this::delete);
        app.delete("/api/days/{dia}", this::deleteDay);
        app.put("/api/days/{dia}/falta", this::falta);
        app.put("/api/days/{dia}/normal", this::normal);
        app.get("/api/day", this::day);
        app.get("/api/holiday", this::holiday);
        app.get("/api/bank", this::bank);
        app.get("/api/sum", this::sum);
        app.get("/api/export/{kind}", this::export);
    }

    private void home(Context ctx) {
        CompanyScope svc = service.apply(ctx);
        ctx.json(svc.getHome().execute());
    }

    private void list(Context ctx) {
        CompanyScope svc = service.apply(ctx);
        String q = ctx.queryParam("q");
        String dia = ctx.queryParam("dia");
        String fromRaw = ctx.queryParam("from");
        String toRaw = ctx.queryParam("to");
        int n = Math.min(1000, Math.max(1, intParam(ctx, "n", 40)));
        int skip = intParam(ctx, "skip", 0);
        boolean range = !isBlank(fromRaw) && !isBlank(toRaw);
        EntriesPage page;
        if (range) {
            LocalDate from = TimesheetRules.parseDate(fromRaw, null);
            LocalDate to = TimesheetRules.parseDate(toRaw, null);
            if (from == null || to == null) throw new Bad("from/to: use uma data como 2026-09-01");
            if (to.isBefore(from)) { LocalDate x = from; from = to; to = x; }
            page = svc.listEntries().entriesRange(from, to, q, n, skip);
        } else {
            page = svc.listEntries().entriesList(q, dia, n, skip);
        }
        Set<LocalDate> extraOff = svc.getDayDetails().calendar().extraDays();
        List<Entry> rows = page.entries();
        EntryTotals tot = page.totals();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("total", page.total());
        out.put("shown", rows.size());
        out.put("skip", skip);
        out.put("mins", tot.mins());
        out.put("dur", tot.dur());
        out.put("hours", tot.hours());
        out.put("open", tot.open());
        out.put("overtime", page.overtime());
        out.put("faltas", page.faltas().stream().map(Str::iso).toList());
        out.put("normais", page.normais().stream().map(Str::iso).toList());
        out.put("entries", rows.stream().map(e -> entryJson(svc, e, extraOff)).toList());
        ctx.json(out);
    }


    private void one(Context ctx) {
        CompanyScope svc = service.apply(ctx);
        ctx.json(entryJson(svc, svc.listEntries().byId(ctx.pathParamAsClass("id", Integer.class).get())));
    }

    private void create(Context ctx) {
        CompanyScope svc = service.apply(ctx);
        EntryReq r = ctx.bodyAsClass(EntryReq.class);
        LocalDate dia = TimesheetRules.parseDate(r.dia(), Time.today());
        LocalTime tin = TimesheetRules.parseTime(r.tin());
        LocalTime tout = TimesheetRules.parseTime(r.tout());
        Entry e = svc.registerEntry().execute(new RegisterEntryUseCase.Command(dia, tin, tout, nz(r.just()), r.flag(r.closeOpen()),
                r.flag(r.confirmMidnight()), r.flag(r.confirmOverlap())));
        ctx.status(HttpStatus.CREATED).json(entryJson(svc, e));
    }

    private void update(Context ctx) {
        CompanyScope svc = service.apply(ctx);
        int id = ctx.pathParamAsClass("id", Integer.class).get();
        EntryReq r = ctx.bodyAsClass(EntryReq.class);
        Entry cur = svc.listEntries().byId(id);
        LocalDate dia = TimesheetRules.parseDate(r.dia(), cur.dia());
        LocalTime tin = r.tin() == null ? cur.tin() : TimesheetRules.parseTime(r.tin());
        LocalTime tout = r.tout() == null ? cur.tout() : TimesheetRules.parseTime(r.tout());
        String just = r.just() == null ? cur.just() : r.just();
        Entry e = svc.updateEntry().execute(new UpdateEntryUseCase.Command(id, dia, tin, tout, just, r.flag(r.confirmMidnight()), r.flag(r.confirmOverlap())));
        ctx.json(entryJson(svc, e));
    }

    private void delete(Context ctx) {
        CompanyScope svc = service.apply(ctx);
        int id = ctx.pathParamAsClass("id", Integer.class).get();
        svc.deleteEntry().execute(id);
        ctx.json(Map.of("ok", true, "id", id));
    }

    private void deleteDay(Context ctx) {
        CompanyScope svc = service.apply(ctx);
        LocalDate d = TimesheetRules.parseDate(ctx.pathParam("dia"), null);
        if (d == null) throw new Bad("data obrigatória");
        int n = svc.deleteDay().execute(d);
        ctx.json(Map.of("ok", true, "deleted", n, "dia", Str.d(d)));
    }

    private void day(Context ctx) {
        CompanyScope svc = service.apply(ctx);
        LocalDate d = TimesheetRules.parseDate(ctx.queryParam("dia"), Time.today());
        List<Entry> rows = svc.listEntries().on(d);

        String lastOut = "";
        LocalTime best = null;
        for (Entry e : rows) if (e.tout() != null && (best == null || e.tout().isAfter(best))) best = e.tout();
        if (best != null) lastOut = Str.t(best);
        List<Entry> open = rows.stream().filter(e -> e.tin() != null && e.tout() == null).toList();
        String off = svc.getDayDetails().holiday(d);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("dia", Str.d(d));
        out.put("diaIso", Str.iso(d));
        out.put("d3", Str.d3(d));
        out.put("holiday", off);
        out.put("falta", svc.getDayDetails().falta(d));
        out.put("normal", svc.getDayDetails().normal(d));
        out.put("lastOut", lastOut);
        out.put("open", open.stream().map(e -> Json.json(e, off)).toList());
        out.put("entries", rows.stream().map(e -> Json.json(e, off)).toList());
        ctx.json(out);
    }

    private void holiday(Context ctx) {
        CompanyScope svc = service.apply(ctx);
        LocalDate d = TimesheetRules.parseDate(ctx.queryParam("dia"), Time.today());
        ctx.json(Map.of("dia", Str.d(d), "off", svc.getDayDetails().holiday(d)));
    }

    private void sum(Context ctx) {
        CompanyScope svc = service.apply(ctx);
        LocalDate from = range(ctx, "from", true);
        LocalDate to = range(ctx, "to", false);
        if (to.isBefore(from)) { LocalDate x = from; from = to; to = x; }
        Report r = svc.generateReport().execute(from, to);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("from", Str.d(from));
        out.put("to", Str.d(to));
        out.put("who", r.h().who());
        out.put("company", r.h().company());
        out.put("total", r.totalLabel());
        out.put("hours", r.totalDec());
        out.put("lines", r.lines().size());
        out.put("open", r.openLines());
        out.put("saldo", r.saldoLabel());
        out.put("saldoMins", r.saldoMins());
        out.put("faltas", r.faltas());
        out.put("plano", r.planoLabel());
        out.put("days", r.summary().stream().map(Json::jsonDay).toList());
        ctx.json(out);
    }

    /** Bank: saldo + plan, the day chart of the month, the accumulation-period history. */
    private void bank(Context ctx) {
        CompanyScope svc = service.apply(ctx);
        String raw = ctx.queryParam("ym");
        YearMonth ym;
        if (raw == null || raw.isBlank()) ym = Time.month();
        else {
            try { ym = YearMonth.parse(raw); }
            catch (RuntimeException e) { throw new Bad("mês: '" + raw + "'  (AAAA-MM)"); }
        }
        var snap = svc.getBankSnapshot().snapshot(ym, 12);
        Map<String, Object> out = new LinkedHashMap<>(Json.jsonBank(snap.bank()));
        out.put("days", snap.days().stream().map(Json::jsonBankDay).toList());
        out.put("periods", snap.periods().stream().map(Json::jsonPeriodSaldo).toList());
        ctx.json(out);
    }

    /** Mark or clear the whole-day falta flag (`{ "on": true|false }`). */
    private void falta(Context ctx) {
        CompanyScope svc = service.apply(ctx);
        LocalDate d = TimesheetRules.parseDate(ctx.pathParam("dia"), null);
        if (d == null) throw new Bad("data obrigatória");
        FaltaReq r = ctx.bodyAsClass(FaltaReq.class);
        boolean on = Boolean.TRUE.equals(r.on());
        String warn = on ? svc.getDayDetails().faltaWarn(d) : "";
        svc.setDayFlag().setFalta(d, on);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", true);
        out.put("dia", Str.d(d));
        out.put("diaIso", Str.iso(d));
        out.put("falta", on);
        out.put("warn", warn);
        ctx.json(out);
    }

    /** Mark or clear the whole-day "dia normal" flag (`{ "on": true|false }`). */
    private void normal(Context ctx) {
        CompanyScope svc = service.apply(ctx);
        LocalDate d = TimesheetRules.parseDate(ctx.pathParam("dia"), null);
        if (d == null) throw new Bad("data obrigatória");
        FlagReq r = ctx.bodyAsClass(FlagReq.class);
        boolean on = Boolean.TRUE.equals(r.on());
        String warn = on ? svc.getDayDetails().normalWarn(d) : "";
        svc.setDayFlag().setNormal(d, on);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", true);
        out.put("dia", Str.d(d));
        out.put("diaIso", Str.iso(d));
        out.put("normal", on);
        out.put("warn", warn);
        ctx.json(out);
    }

    private void export(Context ctx) {
        CompanyScope svc = service.apply(ctx);
        String kind = ctx.pathParam("kind").toLowerCase();
        if (!List.of("pdf", "xls", "csv").contains(kind)) throw new Bad("exportar: pdf, xls ou csv");
        LocalDate from = range(ctx, "from", true);
        LocalDate to = range(ctx, "to", false);
        if (to.isBefore(from)) { LocalDate x = from; from = to; to = x; }
        byte[] bytes = write(svc, kind, from, to);
        String name = Ver.NAME + "-" + Str.iso(from) + "_" + Str.iso(to) + "." + kind;
        String mime = switch (kind) {
            case "pdf" -> "application/pdf";
            case "xls" -> "application/vnd.ms-excel";
            default -> "text/csv; charset=utf-8";
        };
        ctx.contentType(mime);
        ctx.header("Content-Disposition", "attachment; filename=\"" + name + "\"");
        ctx.result(bytes);
    }

    /**
     * Temp file, render, read, delete: the writers take a Path, the HTTP
     * response is built from bytes. (The terminal flow calls the writers
     * directly on its target file.)
     */
    private static byte[] write(CompanyScope svc, String kind, LocalDate from, LocalDate to) {
        Report r = svc.generateReport().execute(from, to);
        if (r.lines().isEmpty()) throw new Problema("nada entre " + new Period(from, to).label());
        try {
            Path tmp = java.nio.file.Files.createTempFile("ponto-", "." + kind);
            try {
                return switch (kind) {
                    case "csv" -> svc.reportExporter().toCsv(r);
                    case "xls" -> svc.reportExporter().toXls(r);
                    case "pdf" -> svc.reportExporter().toPdf(r);
                    default -> throw new Bad("exportar: " + kind);
                };
            } finally {
                java.nio.file.Files.deleteIfExists(tmp);
            }
        } catch (java.io.IOException e) {
            throw new Problema("exportar: " + e.getMessage());
        }
    }

    private static int intParam(Context ctx, String name, int def) {
        String v = ctx.queryParam(name);
        if (v == null || v.isBlank()) return def;
        try { return Math.max(0, Integer.parseInt(v)); }
        catch (NumberFormatException e) { throw new Bad("valor inválido para " + name + ": '" + v + "'"); }
    }

    private LocalDate range(Context ctx, String name, boolean start) {
        CompanyScope svc = service.apply(ctx);
        String q = ctx.queryParam(name);
        if (q != null && !q.isBlank()) return TimesheetRules.parseDate(q, null);
        var home = svc.getHome().execute();
        String fallback = start ? home.min() : home.max();
        if (fallback == null || fallback.isBlank())
            return start ? Time.today().withDayOfMonth(1) : Time.today();
        return TimesheetRules.parseDate(fallback, start ? Time.today().withDayOfMonth(1) : Time.today());
    }


    private static Map<String, Object> entryJson(CompanyScope svc, Entry entry) {
        return entryJson(svc, entry, svc.getDayDetails().calendar().extraDays());
    }

    private static Map<String, Object> entryJson(CompanyScope svc, Entry entry, Set<LocalDate> extraOff) {
        return Json.json(entry, svc.getDayDetails().calendar().off(entry.dia(), extraOff));
    }

    record EntryReq(String dia, String tin, String tout, String just,
                    Boolean closeOpen, Boolean confirmMidnight, Boolean confirmOverlap) {
        boolean flag(Boolean value) { return Boolean.TRUE.equals(value); }
    }

    record FaltaReq(Boolean on) { }

    record FlagReq(Boolean on) { }
}
