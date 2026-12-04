import { useCallback, useEffect, useRef, useState, type FormEvent } from "react";
import { Link, useLocation } from "react-router-dom";
import { api } from "../api";
import {
  SUPPORT_TICKET_FORM_STATUSES,
  SUPPORT_TICKET_STATUSES,
  type KanbanCard,
  type Note,
  type SupportTicket,
  type SupportTicketStatus,
} from "../types";
import { buildTicketsTxt, downloadTxt, ticketExportName } from "./ticketExport";
import { useConfirm } from "../ui/Confirm";

type FormState = {
  id: number | null;
  revision: number;
  code: string;
  title: string;
  url: string;
  status: SupportTicketStatus;
  system: string;
  openedAt: string;
  notes: string;
  noteId: string;
  kanbanCardId: string;
};

function todayIso(): string {
  const d = new Date();
  const y = d.getFullYear();
  const m = String(d.getMonth() + 1).padStart(2, "0");
  const day = String(d.getDate()).padStart(2, "0");
  return `${y}-${m}-${day}`;
}

function emptyForm(): FormState {
  return {
    id: null,
    revision: 0,
    code: "",
    title: "",
    url: "",
    status: "aberto",
    system: "",
    openedAt: todayIso(),
    notes: "",
    noteId: "",
    kanbanCardId: "",
  };
}

function formFromTicket(t: SupportTicket): FormState {
  return {
    id: t.id,
    revision: t.revision,
    code: t.code,
    title: t.title,
    url: t.url,
    status: t.status,
    system: t.system,
    openedAt: t.openedAt,
    notes: t.notes,
    noteId: t.noteId != null ? String(t.noteId) : "",
    kanbanCardId: t.kanbanCardId != null ? String(t.kanbanCardId) : "",
  };
}

function hostOf(rawUrl: string): string {
  try {
    return new URL(rawUrl).hostname.replace(/^www\./, "");
  } catch {
    return rawUrl;
  }
}

export function TicketsPage() {
  const confirm = useConfirm();

  const [tickets, setTickets] = useState<SupportTicket[]>([]);
  const [systems, setSystems] = useState<string[]>([]);
  const [counts, setCounts] = useState<Record<string, number>>({});
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);

  const [statusFilter, setStatusFilter] = useState<string>("");
  const [systemFilter, setSystemFilter] = useState<string>("");
  const [searchInput, setSearchInput] = useState<string>("");
  const [searchQuery, setSearchQuery] = useState<string>("");

  const [formOpen, setFormOpen] = useState(false);
  const [form, setForm] = useState<FormState>(emptyForm);
  const [saving, setSaving] = useState(false);
  const [formError, setFormError] = useState<string | null>(null);

  const [noteOptions, setNoteOptions] = useState<Note[]>([]);
  const [cardOptions, setCardOptions] = useState<KanbanCard[]>([]);
  const [linksLoaded, setLinksLoaded] = useState(false);

  const [copiedKey, setCopiedKey] = useState<string | null>(null);
  const [busyId, setBusyId] = useState<number | null>(null);
  const [expandedNotes, setExpandedNotes] = useState<Set<number>>(new Set());
  const [selected, setSelected] = useState<Set<number>>(new Set());

  // Debounce text search so typing feels snappy without flooding the API
  useEffect(() => {
    const timer = window.setTimeout(() => setSearchQuery(searchInput.trim()), 200);
    return () => window.clearTimeout(timer);
  }, [searchInput]);

  const load = useCallback(async () => {
    setLoading(true);
    setError(null);
    try {
      const res = await api.tickets({
        q: searchQuery || undefined,
        status: statusFilter || undefined,
        system: systemFilter || undefined,
      });
      setTickets(res.tickets);
      setSystems(res.systems);
      setCounts(res.counts);
      // Drop selections that vanished from the current filter.
      setSelected((cur) => {
        if (cur.size === 0) return cur;
        const visible = new Set(res.tickets.map((t) => t.id));
        const next = new Set([...cur].filter((id) => visible.has(id)));
        return next.size === cur.size ? cur : next;
      });
    } catch (e) {
      setError(e instanceof Error ? e.message : "Erro ao carregar chamados.");
    } finally {
      setLoading(false);
    }
  }, [searchQuery, statusFilter, systemFilter]);

  useEffect(() => {
    void load();
  }, [load]);

  // Global search lands here as `/chamados?ticket=<id>`: open that ticket
  // (arquivados nunca abrem o formulário; só ficam marcados para exportação).
  const loc = useLocation();
  const seenTicket = useRef<Set<number>>(new Set());
  useEffect(() => {
    const id = Number(new URLSearchParams(loc.search).get("ticket"));
    if (Number.isNaN(id)) return;
    const t = tickets.find((x) => x.id === id);
    if (t && !seenTicket.current.has(id)) {
      seenTicket.current.add(id);
      if (t.status === "arquivado") toggleSelect(t.id);
      else openEditForm(t);
    }
  }, [loc.search, tickets]);

  const ensureLinkOptions = useCallback(async () => {
    if (linksLoaded) return;
    try {
      const [notesRes, kanbanRes] = await Promise.all([
        api.notes().catch(() => null),
        api.kanban().catch(() => null),
      ]);
      if (notesRes) setNoteOptions(notesRes.notes);
      if (kanbanRes) setCardOptions(kanbanRes.cards);
      setLinksLoaded(true);
    } catch {
      // Optional links remain empty if notes/kanban couldn't be loaded
    }
  }, [linksLoaded]);

  function openNewForm() {
    setForm(emptyForm());
    setFormError(null);
    setFormOpen(true);
    void ensureLinkOptions();
  }

  function openEditForm(t: SupportTicket) {
    setForm(formFromTicket(t));
    setFormError(null);
    setFormOpen(true);
    void ensureLinkOptions();
  }

  function closeForm() {
    setFormOpen(false);
    setFormError(null);
  }

  async function onSubmit(e: FormEvent) {
    e.preventDefault();
    setSaving(true);
    setFormError(null);
    const payload = {
      code: form.code.trim(),
      title: form.title.trim(),
      url: form.url.trim(),
      status: form.status,
      system: form.system.trim(),
      openedAt: form.openedAt,
      notes: form.notes.trim(),
      noteId: form.noteId ? Number(form.noteId) : null,
      kanbanCardId: form.kanbanCardId ? Number(form.kanbanCardId) : null,
    };
    try {
      if (form.id == null) {
        await api.createTicket(payload);
      } else {
        await api.updateTicket(form.id, { ...payload, revision: form.revision });
      }
      setFormOpen(false);
      await load();
    } catch (err) {
      setFormError(err instanceof Error ? err.message : "Não foi possível salvar o chamado.");
    } finally {
      setSaving(false);
    }
  }

  async function onQuickStatus(t: SupportTicket, nextStatus: SupportTicketStatus) {
    if (nextStatus === t.status) return;
    setBusyId(t.id);
    setError(null);
    try {
      await api.updateTicketStatus(t.id, { status: nextStatus, revision: t.revision });
      await load();
    } catch (err) {
      setError(err instanceof Error ? err.message : "Não foi possível atualizar o status.");
    } finally {
      setBusyId(null);
    }
  }

  async function onArchive(t: SupportTicket) {
    const ok = await confirm({
      title: "Arquivar chamado?",
      message: `${t.code ? `[${t.code}] ` : ""}${t.title} sai da lista e só aparece no filtro "Arquivado".`,
      ok: "Arquivar",
    });
    if (!ok) return;
    setBusyId(t.id);
    setError(null);
    try {
      await api.updateTicketStatus(t.id, { status: "arquivado", revision: t.revision });
      setSelected((cur) => {
        const next = new Set(cur);
        next.delete(t.id);
        return next;
      });
      if (form.id === t.id) setFormOpen(false);
      await load();
    } catch (err) {
      setError(err instanceof Error ? err.message : "Não foi possível arquivar o chamado.");
    } finally {
      setBusyId(null);
    }
  }

  async function onRestore(t: SupportTicket) {
    const ok = await confirm({
      title: "Restaurar chamado?",
      message: `${t.code ? `[${t.code}] ` : ""}${t.title} volta para a lista com o status "Aberto".`,
      ok: "Restaurar",
    });
    if (!ok) return;
    setBusyId(t.id);
    setError(null);
    try {
      await api.updateTicketStatus(t.id, { status: "aberto", revision: t.revision });
      if (form.id === t.id) setFormOpen(false);
      await load();
    } catch (err) {
      setError(err instanceof Error ? err.message : "Não foi possível restaurar o chamado.");
    } finally {
      setBusyId(null);
    }
  }

  async function onDelete(t: SupportTicket) {
    const ok = await confirm({
      title: "Excluir chamado?",
      message: `${t.code ? `[${t.code}] ` : ""}${t.title} será removido permanentemente.`,
      ok: "Excluir",
      tone: "stamp",
    });
    if (!ok) return;
    setBusyId(t.id);
    setError(null);
    try {
      await api.removeTicket(t.id);
      setSelected((cur) => {
        const next = new Set(cur);
        next.delete(t.id);
        return next;
      });
      if (form.id === t.id) setFormOpen(false);
      await load();
    } catch (err) {
      setError(err instanceof Error ? err.message : "Não foi possível excluir o chamado.");
    } finally {
      setBusyId(null);
    }
  }

  function toggleSelect(id: number) {
    setSelected((cur) => {
      const next = new Set(cur);
      if (next.has(id)) next.delete(id);
      else next.add(id);
      return next;
    });
  }

  function toggleAllVisible() {
    setSelected((cur) => {
      const ids = tickets.map((t) => t.id);
      const allSelected = ids.length > 0 && ids.every((id) => cur.has(id));
      return allSelected ? new Set<number>() : new Set(ids);
    });
  }

  function clearSelection() {
    setSelected(new Set());
  }

  function onExportSelected() {
    const chosen = tickets.filter((t) => selected.has(t.id));
    if (chosen.length === 0) return;
    downloadTxt(ticketExportName(todayIso()), buildTicketsTxt(chosen));
    clearSelection();
  }

  async function copyText(key: string, value: string) {
    try {
      await navigator.clipboard.writeText(value);
      setCopiedKey(key);
      window.setTimeout(() => setCopiedKey((cur) => (cur === key ? null : cur)), 1500);
    } catch {
      setError("Não foi possível copiar para a área de transferência.");
    }
  }

  const totalCount = counts.total ?? tickets.length;

  return (
    <div className="tickets-page">
      <div className="tickets-toolbar">
        <div className="tickets-chips" role="tablist" aria-label="Filtrar por status">
          <button
            type="button"
            role="tab"
            aria-selected={statusFilter === ""}
            className={"ticket-chip" + (statusFilter === "" ? " active" : "")}
            onClick={() => setStatusFilter("")}
          >
            Todos <span className="ticket-chip-count">{totalCount}</span>
          </button>
          {SUPPORT_TICKET_STATUSES.map((st) => (
            <button
              key={st.id}
              type="button"
              role="tab"
              aria-selected={statusFilter === st.id}
              className={"ticket-chip ticket-chip-" + st.id + (statusFilter === st.id ? " active" : "")}
              onClick={() => setStatusFilter(statusFilter === st.id ? "" : st.id)}
            >
              {st.label} <span className="ticket-chip-count">{counts[st.id] ?? 0}</span>
            </button>
          ))}
        </div>

        <div className="tickets-controls">
          <input
            type="search"
            className="tickets-search"
            placeholder="Buscar por código, título, link, sistema ou observação…"
            aria-label="Buscar chamados"
            value={searchInput}
            onChange={(e) => setSearchInput(e.target.value)}
          />
          {systems.length > 0 && (
            <select
              className="tickets-system-filter"
              aria-label="Filtrar por sistema"
              value={systemFilter}
              onChange={(e) => setSystemFilter(e.target.value)}
            >
              <option value="">Todos os sistemas</option>
              {systems.map((s) => (
                <option key={s} value={s}>{s}</option>
              ))}
            </select>
          )}
          <button type="button" className="btn primary" onClick={openNewForm}>
            + Novo chamado
          </button>
        </div>
      </div>

      {error && (
        <div className="tickets-alert" role="alert">
          {error}
        </div>
      )}

      {tickets.length > 0 && (
        <div className="tickets-select-bar">
          <label className="tickets-select-all">
            <input
              type="checkbox"
              aria-label="Selecionar todos os chamados visíveis"
              checked={tickets.every((t) => selected.has(t.id))}
              onChange={toggleAllVisible}
            />
            <span>Selecionar todos</span>
          </label>
          <span className="tickets-select-count" role="status">
            {selected.size} selecionado{selected.size === 1 ? "" : "s"}
          </span>
          {selected.size > 0 && (
            <button type="button" className="btn" onClick={clearSelection}>Limpar</button>
          )}
          <button
            type="button"
            className="btn primary"
            disabled={selected.size === 0}
            onClick={onExportSelected}
          >
            Exportar ({selected.size})
          </button>
        </div>
      )}

      {formOpen && (
        <form className="card tickets-form" onSubmit={onSubmit} aria-label={form.id == null ? "Novo chamado" : "Editar chamado"}>
          <div className="tickets-form-head">
            <h2>{form.id == null ? "Novo chamado" : "Editar chamado"}</h2>
            <button type="button" className="btn" onClick={closeForm}>Fechar</button>
          </div>

          {formError && (
            <div className="tickets-alert" role="alert">
              {formError}
            </div>
          )}

          <div className="tickets-form-grid">
            <label className="tickets-field">
              <span>Código</span>
              <input
                type="text"
                placeholder="ex: INC-1234"
                maxLength={60}
                value={form.code}
                onChange={(e) => setForm({ ...form, code: e.target.value })}
              />
            </label>

            <label className="tickets-field tickets-field-wide">
              <span>Título *</span>
              <input
                type="text"
                required
                maxLength={200}
                placeholder="Resumo curto do chamado"
                value={form.title}
                onChange={(e) => setForm({ ...form, title: e.target.value })}
              />
            </label>

            <label className="tickets-field tickets-field-full">
              <span>Link (URL) *</span>
              <input
                type="url"
                required
                maxLength={2000}
                placeholder="https://suporte.empresa.com/browse/INC-1234"
                value={form.url}
                onChange={(e) => setForm({ ...form, url: e.target.value })}
              />
            </label>

            <label className="tickets-field">
              <span>Status</span>
              <select
                value={form.status}
                onChange={(e) => setForm({ ...form, status: e.target.value as SupportTicketStatus })}
              >
                {SUPPORT_TICKET_FORM_STATUSES.map((st) => (
                  <option key={st.id} value={st.id}>{st.label}</option>
                ))}
              </select>
            </label>

            <label className="tickets-field">
              <span>Sistema / categoria</span>
              <input
                type="text"
                list="ticket-systems-list"
                maxLength={80}
                placeholder="ex: Jira, Zendesk, TI"
                value={form.system}
                onChange={(e) => setForm({ ...form, system: e.target.value })}
              />
              <datalist id="ticket-systems-list">
                {systems.map((s) => (
                  <option key={s} value={s} />
                ))}
              </datalist>
            </label>

            <label className="tickets-field">
              <span>Data de abertura</span>
              <input
                type="date"
                value={form.openedAt}
                onChange={(e) => setForm({ ...form, openedAt: e.target.value })}
              />
            </label>

            <label className="tickets-field">
              <span>Vincular a Nota (opcional)</span>
              <select
                value={form.noteId}
                onChange={(e) => setForm({ ...form, noteId: e.target.value })}
              >
                <option value="">Nenhuma nota</option>
                {noteOptions.map((n) => (
                  <option key={n.id} value={String(n.id)}>
                    {n.title || `Nota #${n.id}`}
                  </option>
                ))}
              </select>
            </label>

            <label className="tickets-field">
              <span>Vincular a Card do Kanban (opcional)</span>
              <select
                value={form.kanbanCardId}
                onChange={(e) => setForm({ ...form, kanbanCardId: e.target.value })}
              >
                <option value="">Nenhum card</option>
                {cardOptions.map((c) => (
                  <option key={c.id} value={String(c.id)}>
                    {c.title || `Card #${c.id}`}
                  </option>
                ))}
              </select>
            </label>

            <label className="tickets-field tickets-field-full">
              <span>Observações</span>
              <textarea
                rows={3}
                maxLength={4000}
                placeholder="Contexto, próximo passo, pessoa responsável…"
                value={form.notes}
                onChange={(e) => setForm({ ...form, notes: e.target.value })}
              />
            </label>
          </div>

          <div className="tickets-form-actions">
            <button type="button" className="btn" onClick={closeForm} disabled={saving}>
              Cancelar
            </button>
            <button type="submit" className="btn primary" disabled={saving}>
              {saving ? "Salvando…" : form.id == null ? "Salvar chamado" : "Atualizar chamado"}
            </button>
          </div>
        </form>
      )}

      {loading && tickets.length === 0 ? (
        <p className="muted" role="status">Carregando chamados…</p>
      ) : tickets.length === 0 ? (
        <div className="card tickets-empty">
          <p className="tickets-empty-title">
            {statusFilter === "arquivado"
              ? "Nenhum chamado arquivado."
              : totalCount === 0
                ? "Nenhum chamado cadastrado nesta empresa."
                : "Nenhum chamado encontrado para esse filtro."}
          </p>
          <p className="muted">
            {statusFilter === "arquivado"
              ? "Chamados arquivados só aparecem neste filtro."
              : totalCount === 0
                ? "Clique em \"+ Novo chamado\" para guardar o link, código, status e vínculos."
                : "Limpe a busca ou troque o filtro de status/sistema."}
          </p>
        </div>
      ) : (
        <div className="tickets-list">
          {tickets.map((t) => {
            const isClosed = t.status === "resolvido" || t.status === "fechado";
            const isArchived = t.status === "arquivado";
            return (
              <article
                key={t.id}
                className={"card ticket-row"
                  + (isArchived ? " ticket-row-archived" : isClosed ? " ticket-row-closed" : "")}
              >
                <input
                  type="checkbox"
                  className="ticket-select"
                  aria-label={`Selecionar ${t.title}`}
                  checked={selected.has(t.id)}
                  onChange={() => toggleSelect(t.id)}
                />
                <div className="ticket-main">
                  <div className="ticket-top">
                    {t.code && (
                      <button
                        type="button"
                        className="ticket-code"
                        title="Clique para copiar o código"
                        onClick={() => void copyText(`code-${t.id}`, t.code)}
                      >
                        {copiedKey === `code-${t.id}` ? "Copiado!" : t.code}
                      </button>
                    )}
                    <a
                      href={t.url}
                      target="_blank"
                      rel="noopener noreferrer"
                      className="ticket-title"
                    >
                      {t.title}
                    </a>
                    {t.system && <span className="ticket-system">{t.system}</span>}
                  </div>

                  <div className="ticket-meta">
                    <span className="ticket-domain" title={t.url}>{hostOf(t.url)}</span>
                    <span aria-hidden="true">·</span>
                    <span>Aberto em {t.openedAtBr}</span>
                    {t.noteId != null && (
                      <>
                        <span aria-hidden="true">·</span>
                        <Link to={`/notas/${t.noteId}`} className="ticket-link-badge">
                          Nota: {t.noteTitle || `#${t.noteId}`}
                        </Link>
                      </>
                    )}
                    {t.kanbanCardId != null && (
                      <>
                        <span aria-hidden="true">·</span>
                        <Link to="/kanban" className="ticket-link-badge">
                          Kanban: {t.kanbanCardTitle || `#${t.kanbanCardId}`}
                        </Link>
                      </>
                    )}
                  </div>

                  {t.notes && (
                    <>
                      <p
                        className={
                          "ticket-notes" +
                          (!expandedNotes.has(t.id) && t.notes.length > 400 ? " ticket-notes-collapsed" : "")
                        }
                      >
                        {t.notes}
                      </p>
                      {t.notes.length > 400 && (
                        <button
                          type="button"
                          className="ticket-notes-toggle"
                          onClick={() =>
                            setExpandedNotes((cur) => {
                              const next = new Set(cur);
                              if (next.has(t.id)) next.delete(t.id);
                              else next.add(t.id);
                              return next;
                            })
                          }
                        >
                          {expandedNotes.has(t.id) ? "Ver menos" : "Ver mais"}
                        </button>
                      )}
                    </>
                  )}
                </div>

                <div className="ticket-actions">
                  {isArchived ? (
                    <button
                      type="button"
                      className="btn primary"
                      disabled={busyId === t.id}
                      onClick={() => void onRestore(t)}
                    >
                      Restaurar
                    </button>
                  ) : (
                    <select
                      className={"ticket-status-select ticket-status-" + t.status}
                      aria-label={`Status de ${t.title}`}
                      value={t.status}
                      disabled={busyId === t.id}
                      onChange={(e) => void onQuickStatus(t, e.target.value as SupportTicketStatus)}
                    >
                      {SUPPORT_TICKET_FORM_STATUSES.map((st) => (
                        <option key={st.id} value={st.id}>{st.label}</option>
                      ))}
                    </select>
                  )}
                  <a
                    href={t.url}
                    target="_blank"
                    rel="noopener noreferrer"
                    className="btn"
                  >
                    Abrir ↗
                  </a>
                  <button
                    type="button"
                    className="btn"
                    onClick={() => void copyText(`url-${t.id}`, t.url)}
                  >
                    {copiedKey === `url-${t.id}` ? "Copiado!" : "Copiar link"}
                  </button>
                  {!isArchived && (
                    <>
                      <button
                        type="button"
                        className="btn"
                        onClick={() => openEditForm(t)}
                      >
                        Editar
                      </button>
                      <button
                        type="button"
                        className="btn"
                        disabled={busyId === t.id}
                        onClick={() => void onArchive(t)}
                      >
                        Arquivar
                      </button>
                    </>
                  )}
                  <button
                    type="button"
                    className="btn danger"
                    disabled={busyId === t.id}
                    onClick={() => void onDelete(t)}
                  >
                    Excluir
                  </button>
                </div>
              </article>
            );
          })}
        </div>
      )}
    </div>
  );
}
