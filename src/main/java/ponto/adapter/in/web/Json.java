package ponto.adapter.in.web;

import ponto.domain.model.company.Company;
import ponto.domain.model.common.Dur;
import ponto.domain.model.timesheet.Entry;
import ponto.domain.model.timesheet.Holidays;
import ponto.domain.model.notes.Folder;
import ponto.domain.model.kanban.KanbanBlock;
import ponto.domain.model.kanban.KanbanCard;
import ponto.domain.model.kanban.KanbanCardFile;
import ponto.domain.model.kanban.KanbanColumn;
import ponto.domain.model.notes.Note;
import ponto.domain.model.notes.NoteRevision;
import ponto.domain.model.notes.NoteTemplate;
import ponto.domain.model.notes.NoteFile;
import ponto.domain.model.documents.DocFile;
import ponto.domain.model.documents.DocTag;
import ponto.domain.model.timesheet.Report;
import ponto.domain.model.timesheet.BankDay;
import ponto.domain.model.timesheet.BankSummary;
import ponto.domain.model.common.Cols;
import ponto.domain.model.timesheet.PeriodSaldo;
import ponto.domain.model.timesheet.TimesheetRules;
import ponto.domain.model.common.Str;
import ponto.domain.model.tickets.SupportTicket;
import ponto.domain.model.notes.Tag;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The JSON views of one record and of one day summary: those keys are the
 * contract of web/src/types.ts and may not change.
 */
public final class Json {

    private static final Holidays BASE_HOLIDAYS = new Holidays(java.util.List::of);

    public static Map<String, Object> json(Entry e) {
        return json(e, BASE_HOLIDAYS.off(e.dia()));
    }

    public static Map<String, Object> json(Entry e, String off) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", e.id());
        m.put("dia", Str.d(e.dia()));
        m.put("diaIso", Str.iso(e.dia()));
        m.put("d3", Str.d3(e.dia()));
        m.put("off", off == null ? "" : off);
        m.put("tin", Str.t(e.tin()));
        m.put("tout", Str.t(e.tout()));
        m.put("just", e.just());
        m.put("crea", e.crea());
        m.put("dur", Cols.dur(e));
        m.put("hours", Cols.hours(e));
        m.put("open", e.open());
        m.put("closed", e.closed());
        m.put("note", e.empty());
        return m;
    }

    public static Map<String, Object> json(Note n) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", n.id());
        m.put("title", n.title());
        m.put("body", n.body());
        m.put("crea", n.crea());
        m.put("upd", n.upd());
        m.put("revision", n.revision());
        m.put("folderId", n.folderId());
        m.put("tagIds", n.tagIds() == null ? java.util.List.of() : n.tagIds());
        return m;
    }

    public static Map<String, Object> json(NoteRevision r) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", r.id());
        m.put("noteId", r.noteId());
        m.put("title", r.title());
        m.put("body", r.body());
        m.put("created", r.created());
        return m;
    }

    public static Map<String, Object> json(NoteTemplate t) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", t.id());
        m.put("name", t.name());
        m.put("body", t.body());
        m.put("created", t.created());
        return m;
    }

    public static Map<String, Object> json(NoteFile f) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", f.id());
        m.put("noteId", f.noteId());
        m.put("name", f.name());
        m.put("size", f.size());
        m.put("ctype", f.ctype());
        m.put("crea", f.crea());
        return m;
    }

    public static Map<String, Object> json(KanbanCardFile f) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", f.id());
        m.put("cardId", f.cardId());
        m.put("name", f.name());
        m.put("size", f.size());
        m.put("ctype", f.ctype());
        m.put("crea", f.crea());
        return m;
    }

    public static Map<String, Object> json(Tag t) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", t.id());
        m.put("name", t.name());
        m.put("color", t.color());
        m.put("crea", t.crea());
        return m;
    }

    public static Map<String, Object> json(DocFile f) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", f.id());
        m.put("name", f.name());
        m.put("size", f.size());
        m.put("ctype", f.ctype());
        m.put("crea", f.crea());
        return m;
    }

    public static Map<String, Object> json(DocTag t) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", t.id());
        m.put("name", t.name());
        m.put("color", t.color());
        m.put("crea", t.crea());
        return m;
    }

    public static Map<String, Object> json(SupportTicket t) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", t.id());
        m.put("code", t.code());
        m.put("title", t.title());
        m.put("url", t.url());
        m.put("status", t.status().code());
        m.put("statusLabel", t.status().label());
        m.put("system", t.system());
        m.put("openedAt", Str.iso(t.openedAt()));
        m.put("openedAtBr", Str.d(t.openedAt()));
        m.put("notes", t.notes());
        m.put("noteId", t.noteId());
        m.put("noteTitle", t.noteTitle());
        m.put("kanbanCardId", t.kanbanCardId());
        m.put("kanbanCardTitle", t.kanbanCardTitle());
        m.put("revision", t.revision());
        m.put("crea", t.crea());
        m.put("upd", t.upd());
        return m;
    }

    public static Map<String, Object> json(Company c) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", c.id());
        m.put("name", c.name());
        m.put("off", c.off());
        m.put("daily", c.daily());
        m.put("bankPeriod", c.bankPeriod());
        m.put("tolerance", c.tolerance());
        m.put("crea", c.crea());
        return m;
    }

    public static Map<String, Object> json(Folder f) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", f.id());
        m.put("parent", f.parent());
        m.put("name", f.name());
        m.put("crea", f.crea());
        return m;
    }

    public static Map<String, Object> json(KanbanColumn c) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", c.id());
        m.put("name", c.name());
        m.put("position", c.position());
        m.put("crea", c.crea());
        return m;
    }

    public static Map<String, Object> json(KanbanCard c) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", c.id());
        m.put("columnId", c.columnId());
        m.put("title", c.title());
        m.put("body", c.body());
        m.put("done", c.done());
        m.put("due", c.due());
        m.put("project", c.project());
        m.put("position", c.position());
        m.put("revision", c.revision());
        m.put("crea", c.crea());
        m.put("upd", c.upd());
        m.put("blocked", c.blocked());
        m.put("blocks", c.blocks().stream().map(Json::json).toList());
        return m;
    }

    public static Map<String, Object> json(KanbanBlock b) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", b.id());
        m.put("cardId", b.cardId());
        m.put("kind", b.kind());
        m.put("kindLabel", b.kindLabel());
        m.put("reason", b.reason());
        m.put("crea", b.crea());
        m.put("cleared", b.cleared());
        return m;
    }

    public static Map<String, Object> jsonDay(Report.Day d) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("dia", Str.d(d.dia()));
        m.put("diaIso", Str.iso(d.dia()));
        m.put("d3", d.d3());
        m.put("lines", d.lines());
        m.put("mins", d.mins());
        m.put("dur", Dur.hm(d.mins()));
        m.put("hours", d.dec());
        return m;
    }

    /** The bank balance: saldo, jornada, days left and the plan (Web adds days + periods). */
    public static Map<String, Object> jsonBank(BankSummary b) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("ym", b.ym().toString());
        m.put("saldo", b.saldoLabel());
        m.put("saldoMins", b.saldoMins());
        m.put("dailyMins", b.dailyMins());
        m.put("toleranceMins", b.toleranceMins());
        m.put("remaining", b.remaining());
        m.put("planMins", b.planMins());
        m.put("planLabel", b.planLabel());
        m.put("neg", b.neg());
        m.put("period", b.period().wire());
        m.put("periodLabel", b.period().label());
        m.put("blockLabel", b.blockLabel());
        m.put("from", Str.iso(b.from()));
        m.put("to", Str.iso(b.to()));
        return m;
    }

    public static Map<String, Object> jsonBankDay(BankDay d) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("dia", Str.d(d.dia()));
        m.put("diaIso", Str.iso(d.dia()));
        m.put("d3", Str.d3(d.dia()));
        m.put("mins", d.mins());
        m.put("dur", Dur.hm(d.mins()));
        m.put("hours", Str.n(d.mins() / 60.0));
        m.put("falta", d.falta());
        m.put("normal", d.normal());
        m.put("kind", d.kind());
        return m;
    }

    public static Map<String, Object> jsonPeriodSaldo(PeriodSaldo p) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("key", p.key());
        m.put("label", p.label());
        m.put("from", Str.iso(p.from()));
        m.put("to", Str.iso(p.to()));
        m.put("fromYm", p.fromYm().toString());
        m.put("toYm", p.toYm().toString());
        m.put("saldo", Dur.signed(p.saldoMins()));
        m.put("saldoMins", p.saldoMins());
        return m;
    }
}
