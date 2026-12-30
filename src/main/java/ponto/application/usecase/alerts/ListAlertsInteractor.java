package ponto.application.usecase.alerts;

import ponto.application.port.in.alerts.ListAlertsQuery;
import ponto.application.port.in.files.GetStorageStatusQuery;
import ponto.application.port.in.kanban.GetKanbanBoardQuery;
import ponto.application.port.in.tickets.ListTicketsQuery;
import ponto.application.port.in.timesheet.GetHomeQuery;
import ponto.application.port.out.AlertSettingsRepository;
import ponto.application.port.out.AttachmentRepository;
import ponto.domain.model.alerts.Alert;
import ponto.domain.model.alerts.AlertKind;
import ponto.domain.model.alerts.AlertRules;
import ponto.domain.model.alerts.AlertSettings;
import ponto.domain.model.alerts.AlertsView;
import ponto.domain.model.alerts.SyncFailure;
import ponto.domain.model.common.Str;
import ponto.domain.model.common.Time;
import ponto.domain.model.kanban.KanbanBlock;
import ponto.domain.model.kanban.KanbanCard;
import ponto.domain.model.kanban.KanbanColumn;
import ponto.domain.model.tickets.SupportTicket;
import ponto.domain.model.timesheet.HomeView;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.IntSupplier;
import java.util.function.Supplier;

/**
 * Composes the per-domain queries into the alerts center view: old tickets,
 * overdue/stuck cards and open blocks, negative month balance, storage health
 * and file sync. Pure orchestration — every rule lives in {@link AlertRules}
 * and the thresholds in the per-company {@link AlertSettings}. No new cache:
 * the underlying queries already go through their own ReadCachePort.
 */
public final class ListAlertsInteractor implements ListAlertsQuery {

    /** Hard cap so a huge board never floods the bell. */
    static final int CAP = 100;

    /** An "uploading" file older than this is a stuck upload, not a transient state. */
    static final long UPLOADING_STUCK_MINUTES = 10;

    private static final DateTimeFormatter[] STAMPS = {
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS"),
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"),
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"),
    };

    private final ListTicketsQuery tickets;
    private final GetKanbanBoardQuery kanban;
    private final GetHomeQuery home;
    private final GetStorageStatusQuery storage;
    private final AttachmentRepository attachments;
    private final AlertSettingsRepository settingsRepo;
    private final IntSupplier companyId;
    private final Supplier<LocalDate> today;

    public ListAlertsInteractor(ListTicketsQuery tickets, GetKanbanBoardQuery kanban,
                                GetHomeQuery home, GetStorageStatusQuery storage,
                                AttachmentRepository attachments, AlertSettingsRepository settingsRepo,
                                IntSupplier companyId, Supplier<LocalDate> today) {
        this.tickets = tickets;
        this.kanban = kanban;
        this.home = home;
        this.storage = storage;
        this.attachments = attachments;
        this.settingsRepo = settingsRepo;
        this.companyId = companyId;
        this.today = today;
    }

    @Override
    public AlertsView execute() {
        int cid = companyId.getAsInt();
        AlertSettings s = settingsRepo.load(cid);
        LocalDate t = today.get();
        List<Alert> alerts = new ArrayList<>();

        // 1. Old tickets (active statuses only — resolved/closed/archived never alert).
        for (SupportTicket tk : tickets.list(null, null, null)) {
            if (AlertRules.ticketOld(tk, t, s.ticketDays())) {
                long days = ChronoUnit.DAYS.between(tk.openedAt(), t);
                alerts.add(new Alert("ticket-old:" + tk.id(), AlertKind.TICKET_OLD, nz(tk.title()),
                        "Aberto há " + days + (days == 1 ? " dia" : " dias") + " (status " + statusLabel(tk) + ")",
                        "/chamados?ticket=" + tk.id(), Str.iso(tk.openedAt())));
            }
        }

        // 2. Kanban: overdue, stuck and long-open blocks.
        Map<Integer, Boolean> doneByColumn = new HashMap<>();
        for (KanbanColumn col : kanban.columns()) doneByColumn.put(col.id(), AlertRules.isDoneColumn(col.name()));
        for (KanbanCard card : kanban.cards()) {
            boolean done = doneByColumn.getOrDefault(card.columnId(), false);
            if (AlertRules.cardOverdue(card, done, t)) {
                alerts.add(new Alert("card-overdue:" + card.id(), AlertKind.CARD_OVERDUE, nz(card.title()),
                        "Venceu em " + Str.d(LocalDate.parse(card.due())), "/kanban?card=" + card.id(), card.due()));
            }
            if (AlertRules.cardStuck(card, done, t, s.cardStuckDays())) {
                long days = ChronoUnit.DAYS.between(LocalDate.parse(card.upd().substring(0, 10)), t);
                alerts.add(new Alert("card-stuck:" + card.id(), AlertKind.CARD_STUCK, nz(card.title()),
                        "Sem atualização há " + days + (days == 1 ? " dia" : " dias"),
                        "/kanban?card=" + card.id(), card.upd()));
            }
            for (KanbanBlock b : card.blocks()) {
                if (AlertRules.blockOpen(b, t, s.blockDays())) {
                    alerts.add(new Alert("block-open:" + b.id(), AlertKind.BLOCK_OPEN, nz(card.title()),
                            b.kindLabel() + ": " + b.reason(), "/kanban?card=" + card.id(), b.crea()));
                }
            }
        }

        // 3. Negative balance in the current accumulation period.
        HomeView h = home.execute();
        if (AlertRules.balanceNegative(h)) {
            String where = h.bankBlockLabel().isEmpty() ? "no banco" : "no bloco " + h.bankBlockLabel();
            alerts.add(new Alert("balance-negative", AlertKind.BALANCE_NEGATIVE, "Saldo de horas negativo",
                    h.saldo() + " " + where, "/soma", ""));
        }

        // 4. Storage down (configured but unreachable).
        if (storage.configured() && !storage.storageUp()) {
            alerts.add(new Alert("storage-down", AlertKind.SYNC_FAILED, "Armazenamento indisponível",
                    storage.pending() + " objeto(s) na fila", "/documentos", ""));
        }

        // 5. File sync: failed, or stuck "uploading" past the transient window.
        LocalDateTime now = LocalDateTime.now(Time.clock());
        for (SyncFailure f : attachments.syncFailures(cid)) {
            if ("doc".equals(f.kind())) {
                String detail = "failed".equals(f.state())
                        ? "Falha: " + Str.cut(nz(f.error()), 120)
                        : "Aguardando envio";
                alerts.add(new Alert("doc-pending:" + f.id(), AlertKind.DOC_PENDING, nz(f.name()),
                        detail, "/documentos?doc=" + f.id(), nz(f.crea())));
                continue;
            }
            boolean failed = "failed".equals(f.state());
            if (!failed && !stuckUpload(f, now)) continue; // fresh upload in flight: transient
            String detail = failed
                    ? "Falha: " + Str.cut(nz(f.error()), 120)
                    : "Envio travado — tente novamente";
            String route = "note".equals(f.kind()) ? "/notas/" + f.parentId() : "/kanban?card=" + f.parentId();
            alerts.add(new Alert("sync-failed:" + f.kind() + ":" + f.id(), AlertKind.SYNC_FAILED,
                    nz(f.name()), detail, route, nz(f.crea())));
        }

        // 6. Order: severity (alta > media > baixa), then `when` desc (empty last); cap.
        alerts.sort(Comparator.comparingInt((Alert a) -> a.kind().severityRank())
                .thenComparing(Alert::when, Comparator.reverseOrder()));
        if (alerts.size() > CAP) alerts = alerts.subList(0, CAP);
        return new AlertsView(alerts, s);
    }

    /** An "uploading" file whose creation stamp is older than the stuck threshold. */
    private static boolean stuckUpload(SyncFailure f, LocalDateTime now) {
        LocalDateTime crea = stamp(f.crea());
        return crea != null && crea.isBefore(now.minusMinutes(UPLOADING_STUCK_MINUTES));
    }

    private static String statusLabel(SupportTicket tk) {
        return tk.status() == null ? "" : tk.status().label().toLowerCase(Locale.ROOT);
    }

    /** Parses the "yyyy-MM-dd HH:mm[:ss[.SSS]]" stamps the db writes; null when unusable. */
    private static LocalDateTime stamp(String raw) {
        if (raw == null || raw.isBlank()) return null;
        String s = raw.trim();
        for (DateTimeFormatter f : STAMPS) {
            try { return LocalDateTime.parse(s, f); } catch (DateTimeParseException ignored) { }
        }
        try { return LocalDate.parse(s.substring(0, 10)).atStartOfDay(); }
        catch (RuntimeException e) { return null; }
    }

    private static String nz(String s) { return s == null ? "" : s; }
}