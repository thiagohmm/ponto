import { useEffect, useMemo, useRef, useState, type DragEvent } from "react";
import { Link, useLocation } from "react-router-dom";
import { api } from "../api";
import { KANBAN_BLOCK_KINDS, type KanbanCard, type KanbanColumn, type SupportTicket } from "../types";
import { ApiError } from "../types";
import { useConfirm } from "../ui/Confirm";
import { KanbanAttachments } from "./KanbanAttachments";

type Board = { columns: KanbanColumn[]; cards: KanbanCard[] };

/** "2026-12-31" -> "31/12/2026". */
function fmtBr(iso: string) {
  const [y, m, d] = iso.split("-");
  return d ? `${d}/${m}/${y}` : iso;
}

export function KanbanPage() {
  const confirm = useConfirm();
  const [board, setBoard] = useState<Board>({ columns: [], cards: [] });
  const [err, setErr] = useState("");
  const [busy, setBusy] = useState(false);
  const [dropOn, setDropOn] = useState<string | null>(null);
  const [editing, setEditing] = useState<KanbanCard | null>(null);
  const [draftTitle, setDraftTitle] = useState("");
  const [draftBody, setDraftBody] = useState("");
  const [draftDone, setDraftDone] = useState("");
  const [draftDue, setDraftDue] = useState("");
  const [draftProject, setDraftProject] = useState("");
  const [projectFilter, setProjectFilter] = useState<string | null>(null);
  const [groupByProject, setGroupByProject] = useState(false);
  const [renameId, setRenameId] = useState<number | null>(null);
  const [renameValue, setRenameValue] = useState("");
  const [blockKind, setBlockKind] = useState<string>(KANBAN_BLOCK_KINDS[0].id);
  const [blockReason, setBlockReason] = useState("");
  const [allTickets, setAllTickets] = useState<SupportTicket[] | null>(null);
  const [ticketChoice, setTicketChoice] = useState<string>("");
  const [newTicket, setNewTicket] = useState({ code: "", title: "", url: "", system: "" });
  const [linkTicketId, setLinkTicketId] = useState<string>("");
  const dragged = useRef(false);
  const dragging = useRef<number | null>(null);
  const draggingColumn = useRef<number | null>(null);
  const todayIso = useMemo(() => {
    const t = new Date();
    return t.getFullYear() + "-" + String(t.getMonth() + 1).padStart(2, "0") + "-" + String(t.getDate()).padStart(2, "0");
  }, []);

  async function reload() {
    const data = await api.kanban();
    setBoard(data);
  }

  useEffect(() => {
    reload().catch((e: unknown) => setErr(e instanceof Error ? e.message : "erro"));
  }, []);

  // Global search lands here as `/kanban?card=<id>`: open that card.
  const loc = useLocation();
  const seenCard = useRef<Set<number>>(new Set());
  useEffect(() => {
    const id = Number(new URLSearchParams(loc.search).get("card"));
    if (Number.isNaN(id)) return;
    const card = board.cards.find((c) => c.id === id);
    if (card && !seenCard.current.has(id)) {
      seenCard.current.add(id);
      openEdit(card);
    }
  }, [loc.search, board]);

  // Distinct non-empty projects across all cards, sorted for the filter chips.
  const projects = useMemo(() => {
    const set = new Set<string>();
    for (const c of board.cards) if (c.project) set.add(c.project);
    return [...set].sort((a, b) => a.localeCompare(b, "pt-BR"));
  }, [board.cards]);

  const hasUnprojected = useMemo(
    () => board.cards.some((c) => !c.project),
    [board.cards],
  );

  // If the selected filter no longer matches any card, fall back to "todos".
  useEffect(() => {
    if (projectFilter == null) return;
    const stillThere = projectFilter === "" ? hasUnprojected : projects.includes(projectFilter);
    if (!stillThere) setProjectFilter(null);
  }, [projects, hasUnprojected, projectFilter]);

  const filteredCards = useMemo(() => {
    if (projectFilter == null) return board.cards;
    return board.cards.filter((c) => (c.project ?? "") === projectFilter);
  }, [board.cards, projectFilter]);

  const cardsByColumn = useMemo(() => {
    const map = new Map<number, KanbanCard[]>();
    for (const c of filteredCards) {
      let list = map.get(c.columnId);
      if (!list) { list = []; map.set(c.columnId, list); }
      list.push(c);
    }
    for (const list of map.values()) list.sort((a, b) => a.position - b.position || a.id - b.id);
    return map;
  }, [filteredCards]);

  function cardsOf(columnId: number) {
    return cardsByColumn.get(columnId) ?? [];
  }

  // Sections for "por projeto" mode: one per project with cards (after the
  // active filter), plus "Sem projeto" last when there are unprojected cards.
  const sections = useMemo(() => {
    const set = new Set<string>();
    let none = false;
    for (const c of filteredCards) {
      if (c.project) set.add(c.project);
      else none = true;
    }
    const list = [...set].sort((a, b) => a.localeCompare(b, "pt-BR"));
    if (none) list.push("");
    return list;
  }, [filteredCards]);

  async function addColumn() {
    setBusy(true);
    setErr("");
    try {
      const col = await api.createKanbanColumn({ name: "Nova coluna" });
      setBoard((cur) => ({ ...cur, columns: [...cur.columns, col] }));
    } catch (e) {
      setErr(e instanceof Error ? e.message : "não criou a coluna");
    } finally {
      setBusy(false);
    }
  }

  async function saveRename(col: KanbanColumn) {
    const name = renameValue.trim() || col.name;
    setRenameId(null);
    if (name === col.name) return;
    setBusy(true);
    setErr("");
    try {
      const next = await api.updateKanbanColumn(col.id, { name });
      setBoard((cur) => ({ ...cur, columns: cur.columns.map((c) => (c.id === next.id ? next : c)) }));
    } catch (e) {
      setErr(e instanceof Error ? e.message : "não renomeou");
    } finally {
      setBusy(false);
    }
  }

  async function removeColumn(col: KanbanColumn) {
    if (protectedColumn(col.name)) {
      setErr("coluna padrão não pode ser apagada");
      return;
    }
    const count = board.cards.filter((c) => c.columnId === col.id).length;
    const ok = await confirm({
      title: "Apagar coluna?",
      message: count
        ? `A coluna “${col.name}” e ${count} cartão(ões) serão apagados.`
        : `A coluna “${col.name}” será apagada.`,
      ok: "Apagar",
      tone: "stamp",
    });
    if (!ok) return;
    setBusy(true);
    setErr("");
    try {
      await api.removeKanbanColumn(col.id);
      if (editing && editing.columnId === col.id) setEditing(null);
      setBoard((cur) => ({
        columns: cur.columns.filter((c) => c.id !== col.id).map((c, i) => ({ ...c, position: i })),
        cards: cur.cards.filter((c) => c.columnId !== col.id),
      }));
    } catch (e) {
      setErr(e instanceof Error ? e.message : "não apagou");
    } finally {
      setBusy(false);
    }
  }

  async function addCard(columnId: number) {
    setBusy(true);
    setErr("");
    try {
      const card = await api.createKanbanCard({ title: "Novo cartão", body: "", columnId });
      setBoard((cur) => ({ ...cur, cards: [...cur.cards, card] }));
      openEdit(card);
    } catch (e) {
      setErr(e instanceof Error ? e.message : "não criou o cartão");
    } finally {
      setBusy(false);
    }
  }

  function normalizeColumnName(name: string) {
    return name.trim().toLocaleLowerCase("pt-BR").replace(/\s+/g, " ");
  }

  function doneColumn(name: string) {
    return normalizeColumnName(name) === "feito";
  }

  function protectedColumn(name: string) {
    const n = normalizeColumnName(name);
    return n === "a fazer" || n === "em andamento" || n === "feito";
  }

  function openEdit(card: KanbanCard) {
    setEditing(card);
    setDraftTitle(card.title);
    setDraftBody(card.body);
    setDraftDone(card.done ?? "");
    setDraftDue(card.due ?? "");
    setDraftProject(card.project ?? "");
    setBlockKind(KANBAN_BLOCK_KINDS[0].id);
    setBlockReason("");
    setTicketChoice("");
    setNewTicket({ code: "", title: "", url: "", system: "" });
    setLinkTicketId("");
    setAllTickets(null);
    void refreshTickets();
  }

  async function refreshTickets() {
    try {
      const list = await api.tickets();
      setAllTickets(list.tickets);
    } catch {
      setAllTickets([]);
    }
  }

  const openTickets = (allTickets ?? []).filter(
    (t) => t.status !== "resolvido" && t.status !== "fechado",
  );

  const linkedTickets = (allTickets ?? []).filter(
    (t) => t.kanbanCardId === editing?.id,
  );

  async function saveCard() {
    if (!editing) return;
    setBusy(true);
    setErr("");
    try {
      const next = await api.updateKanbanCard(editing.id, {
        title: draftTitle,
        body: draftBody,
        done: draftDone,
        due: draftDue,
        project: draftProject,
        revision: editing.revision,
      });
      setEditing(next);
      setDraftTitle(next.title);
      setDraftBody(next.body);
      setDraftDone(next.done ?? "");
      setDraftDue(next.due ?? "");
      setDraftProject(next.project ?? "");
      setBoard((cur) => ({ ...cur, cards: cur.cards.map((c) => (c.id === next.id ? next : c)) }));
    } catch (e) {
      if (e instanceof ApiError && e.status === 409) {
        setErr(e.message);
        try {
          const data = await api.kanban();
          setBoard(data);
          const fresh = data.cards.find((c) => c.id === editing.id);
          if (fresh) {
            setEditing(fresh);
            setDraftTitle(fresh.title);
            setDraftBody(fresh.body);
            setDraftDone(fresh.done ?? "");
            setDraftDue(fresh.due ?? "");
            setDraftProject(fresh.project ?? "");
          }
        } catch { /* ignore */ }
      } else {
        setErr(e instanceof Error ? e.message : "não salvou");
      }
    } finally {
      setBusy(false);
    }
  }

  async function removeCard() {
    if (!editing) return;
    const ok = await confirm({
      title: "Apagar cartão?",
      message: `O cartão “${editing.title || "sem título"}” será apagado.`,
      ok: "Apagar",
      tone: "stamp",
    });
    if (!ok) return;
    setBusy(true);
    setErr("");
    try {
      const removedId = editing.id;
      await api.removeKanbanCard(removedId);
      setEditing(null);
      setBoard((cur) => ({ ...cur, cards: cur.cards.filter((c) => c.id !== removedId) }));
    } catch (e) {
      setErr(e instanceof Error ? e.message : "não apagou");
    } finally {
      setBusy(false);
    }
  }

  async function blockCard() {
    if (!editing) return;
    const reason = blockReason.trim();
    if (!reason) {
      setErr("informe o motivo do bloqueio");
      return;
    }
    if (blockKind === "chamado") {
      if (ticketChoice === "new" && (!newTicket.title.trim() || !newTicket.url.trim())) {
        setErr("informe título e link do novo chamado");
        return;
      }
      if (ticketChoice && ticketChoice !== "new" && !allTickets?.some((t) => String(t.id) === ticketChoice)) {
        setErr("chamado não encontrado");
        return;
      }
    }
    const choice = blockKind === "chamado" ? ticketChoice : "";
    const nt = { ...newTicket };
    setBusy(true);
    setErr("");
    try {
      const next = await api.blockKanbanCard(editing.id, { kind: blockKind, reason });
      setEditing(next);
      setBlockReason("");
      setTicketChoice("");
      setNewTicket({ code: "", title: "", url: "", system: "" });
      setBoard((cur) => ({ ...cur, cards: cur.cards.map((c) => (c.id === next.id ? next : c)) }));
      if (choice) {
        await linkTicket(next.id, choice, nt);
      }
      void refreshTickets();
    } catch (e) {
      setErr(e instanceof Error ? e.message : "não bloqueou");
    } finally {
      setBusy(false);
    }
  }

  async function linkTicket(cardId: number, choice: string, nt: { code: string; title: string; url: string; system: string }) {
    if (choice === "new") {
      await api.createTicket({
        code: nt.code.trim() || undefined,
        title: nt.title.trim(),
        url: nt.url.trim(),
        status: "aberto",
        system: nt.system.trim() || undefined,
        noteId: null,
        kanbanCardId: cardId,
      });
      return;
    }
    if (choice) {
      const t = (allTickets ?? []).find((x) => String(x.id) === choice);
      if (!t) throw new Error("chamado não encontrado");
      await api.updateTicket(t.id, {
        code: t.code,
        title: t.title,
        url: t.url,
        status: t.status,
        system: t.system,
        openedAt: t.openedAt,
        notes: t.notes,
        noteId: t.noteId ?? null,
        kanbanCardId: cardId,
        revision: t.revision,
      });
    }
  }

  async function linkExistingNow(ticketId: number) {
    if (!editing) return;
    const t = (allTickets ?? []).find((x) => x.id === ticketId);
    if (!t) {
      setErr("chamado não encontrado");
      return;
    }
    setBusy(true);
    setErr("");
    try {
      await api.updateTicket(t.id, {
        code: t.code,
        title: t.title,
        url: t.url,
        status: t.status,
        system: t.system,
        openedAt: t.openedAt,
        notes: t.notes,
        noteId: t.noteId ?? null,
        kanbanCardId: editing.id,
        revision: t.revision,
      });
      setLinkTicketId("");
      void refreshTickets();
    } catch (e) {
      setErr(e instanceof Error ? e.message : "não linkou o chamado");
    } finally {
      setBusy(false);
    }
  }

  async function unblockCard() {
    if (!editing) return;
    const ok = await confirm({
      title: "Desbloquear cartão?",
      message: "O histórico de bloqueio permanece. Depois disso o cartão pode ser movido para qualquer coluna.",
      ok: "Desbloquear",
    });
    if (!ok) return;
    setBusy(true);
    setErr("");
    try {
      const next = await api.unblockKanbanCard(editing.id);
      setEditing(next);
      setBoard((cur) => ({ ...cur, cards: cur.cards.map((c) => (c.id === next.id ? next : c)) }));
    } catch (e) {
      setErr(e instanceof Error ? e.message : "não desbloqueou");
    } finally {
      setBusy(false);
    }
  }

  function dragPayload(e: DragEvent, cardId: number) {
    dragged.current = true;
    dragging.current = cardId;
    draggingColumn.current = null;
    e.dataTransfer.setData("text/plain", "card:" + cardId);
    e.dataTransfer.effectAllowed = "move";
  }

  function dragColumnPayload(e: DragEvent, columnId: number) {
    dragged.current = true;
    dragging.current = null;
    draggingColumn.current = columnId;
    e.dataTransfer.setData("text/plain", "column:" + columnId);
    e.dataTransfer.effectAllowed = "move";
  }

  function allowDrop(e: DragEvent, key: string, columnId: number) {
    if (draggingColumn.current != null) return;
    const card = board.cards.find((c) => c.id === dragging.current);
    if (card?.blocked && doneColumn(board.columns.find((c) => c.id === columnId)?.name ?? "")) {
      e.dataTransfer.dropEffect = "none";
      return;
    }
    e.preventDefault();
    e.dataTransfer.dropEffect = "move";
    setDropOn((cur) => (cur === key ? cur : key));
  }

  function allowColumnDrop(e: DragEvent, key: string) {
    if (draggingColumn.current == null) return;
    e.preventDefault();
    e.stopPropagation();
    e.dataTransfer.dropEffect = "move";
    setDropOn((cur) => (cur === key ? cur : key));
  }

  async function dropColumn(e: DragEvent, position: number) {
    e.preventDefault();
    e.stopPropagation();
    setDropOn(null);
    const raw = e.dataTransfer.getData("text/plain");
    if (!raw.startsWith("column:")) return;
    const columnId = Number(raw.slice(7));
    if (!columnId) return;
    const cols = [...board.columns].sort((a, b) => a.position - b.position || a.id - b.id);
    const from = cols.findIndex((c) => c.id === columnId);
    if (from < 0) return;
    let pos = Math.max(0, Math.min(position, cols.length));
    if (from < pos) pos = Math.max(0, pos - 1);
    if (from === pos) return;

    const prev = board;
    const moved = cols[from];
    const next = cols.filter((c) => c.id !== columnId);
    next.splice(pos, 0, moved);
    setBoard((cur) => ({
      ...cur,
      columns: next.map((c, i) => ({ ...c, position: i })),
    }));

    try {
      await api.updateKanbanColumn(columnId, { position: pos });
    } catch (e) {
      setBoard(prev);
      setErr(e instanceof Error ? e.message : "não moveu a coluna");
    }
  }

  async function dropCard(e: DragEvent, columnId: number, rendered: KanbanCard[], position: number) {
    e.preventDefault();
    setDropOn(null);
    const raw = e.dataTransfer.getData("text/plain");
    if (!raw.startsWith("card:")) return;
    const cardId = Number(raw.slice(5));
    if (!cardId) return;
    const card = board.cards.find((c) => c.id === cardId);
    if (!card) return;
    if (card.blocked && doneColumn(board.columns.find((c) => c.id === columnId)?.name ?? "")) {
      setErr("cartão bloqueado não pode ir para Feito");
      return;
    }
    // `position` is an index in the rendered list (filter/grouping may hide
    // cards); map it to a position in the full column before moving.
    const anchor = rendered[position];
    const full = board.cards
      .filter((c) => c.columnId === columnId && c.id !== cardId)
      .sort((a, b) => a.position - b.position || a.id - b.id);
    let pos: number;
    if (anchor) {
      if (anchor.id === cardId) return; // dropping before itself
      const idx = full.findIndex((c) => c.id === anchor.id);
      pos = idx < 0 ? full.length : idx;
    } else {
      // End of the rendered list: land after its last card when visible.
      const last = rendered[rendered.length - 1];
      if (last && last.id !== cardId) {
        const idx = full.findIndex((c) => c.id === last.id);
        pos = idx < 0 ? full.length : idx + 1;
      } else {
        pos = full.length;
      }
    }
    if (card.columnId === columnId && card.position === pos) return;

    const prev = board;
    setBoard((cur) => {
      const remaining = cur.cards.filter((c) => c.id !== cardId);
      const byColumn = (id: number) =>
        remaining
          .filter((c) => c.columnId === id)
          .sort((a, b) => a.position - b.position || a.id - b.id);
      const target = byColumn(columnId);
      target.splice(Math.max(0, Math.min(pos, target.length)), 0, { ...card, columnId, position: pos });
      const moved = target.map((c, i) => ({ ...c, columnId, position: i }));
      const oldCol =
        card.columnId === columnId
          ? []
          : byColumn(card.columnId).map((c, i) => ({ ...c, position: i }));
      const other = remaining.filter(
        (c) => c.columnId !== columnId && c.columnId !== card.columnId,
      );
      return { ...cur, cards: [...other, ...oldCol, ...moved] };
    });

    try {
      await api.moveKanbanCard(cardId, { columnId, position: pos });
    } catch (e) {
      setBoard(prev);
      setErr(e instanceof Error ? e.message : "não moveu");
    }
  }

  function renderColumn(col: KanbanColumn, cards: KanbanCard[], colIndex: number, dropPrefix: string, dragCol: boolean) {
    const colDone = doneColumn(col.name);
    return (
      <div key={dropPrefix + col.id} className="kanban-column-slot">
        {dragCol && (
          <div
            className={"kanban-column-drop" + (dropOn === "col-before:" + colIndex ? " on" : "")}
            onDragOver={(e) => allowColumnDrop(e, "col-before:" + colIndex)}
            onDrop={(e) => dropColumn(e, colIndex)}
          />
        )}
        <section
          className={"kanban-column" + (dropOn === "col:" + dropPrefix + col.id ? " drop" : "")}
          onDragOver={(e) => {
            if (draggingColumn.current != null) allowColumnDrop(e, "col-before:" + colIndex);
            else allowDrop(e, "col:" + dropPrefix + col.id, col.id);
          }}
          onDragLeave={() => setDropOn(null)}
          onDrop={(e) => {
            const raw = e.dataTransfer.getData("text/plain");
            if (raw.startsWith("column:")) dropColumn(e, colIndex);
            else dropCard(e, col.id, cards, cards.length);
          }}
        >
          <header className="kanban-column-head">
            {renameId === col.id ? (
              <input
                className="kanban-rename"
                value={renameValue}
                autoFocus
                onChange={(e) => setRenameValue(e.target.value)}
                onBlur={() => saveRename(col)}
                onKeyDown={(e) => {
                  if (e.key === "Enter") (e.target as HTMLInputElement).blur();
                  if (e.key === "Escape") setRenameId(null);
                }}
              />
            ) : (
              <button
                type="button"
                className="kanban-column-title"
                draggable={dragCol}
                onDragStart={dragCol ? (e) => dragColumnPayload(e, col.id) : undefined}
                onDragEnd={() => {
                  setDropOn(null);
                  dragged.current = false;
                  draggingColumn.current = null;
                }}
                onClick={() => {
                  if (dragged.current) {
                    dragged.current = false;
                    return;
                  }
                  setRenameId(col.id);
                  setRenameValue(col.name);
                }}
                title={dragCol ? "Arrastar para reordenar · clicar para renomear" : "Clicar para renomear"}
              >
                {col.name}
                <small>{cards.length}</small>
              </button>
            )}
            <div className="kanban-column-actions">
              <button type="button" className="btn" disabled={busy} onClick={() => addCard(col.id)}>+ Cartão</button>
              {!protectedColumn(col.name) && (
                <button type="button" className="btn danger" disabled={busy} onClick={() => removeColumn(col)}>Apagar</button>
              )}
            </div>
          </header>
          <div className="kanban-cards">
            {cards.map((card, index) => (
              <div key={card.id} className="kanban-slot">
                <div
                  className={"kanban-drop" + (dropOn === "before:" + dropPrefix + col.id + ":" + index ? " on" : "")}
                  onDragOver={(e) => { e.stopPropagation(); allowDrop(e, "before:" + dropPrefix + col.id + ":" + index, col.id); }}
                  onDrop={(e) => { e.stopPropagation(); dropCard(e, col.id, cards, index); }}
                />
                <article
                  className={"kanban-card" + (editing?.id === card.id ? " active" : "") + (card.blocked ? " blocked" : "")}
                  draggable
                  onDragStart={(e) => dragPayload(e, card.id)}
                  onDragEnd={() => { setDropOn(null); dragged.current = false; dragging.current = null; }}
                  onClick={() => { if (!dragged.current) openEdit(card); dragged.current = false; }}
                >
                  <strong>{card.title || "Sem título"}</strong>
                  {card.body.trim() ? <p>{card.body.trim().slice(0, 120)}</p> : null}
                  {card.blocked && card.blocks.filter((b) => !b.cleared).map((b) => {
                    const reason = b.reason.trim();
                    return (
                      <p key={b.id} className="kanban-block">
                        {b.kindLabel}: {reason.slice(0, 120)}{reason.length > 120 ? "…" : ""}
                      </p>
                    );
                  })}
                  {card.project && <span className="kanban-project">{card.project}</span>}
                  {card.due && !colDone && (
                    <span className={"kanban-due" + (card.due < todayIso ? " overdue" : "")}>
                      {card.due < todayIso ? "Venceu " + fmtBr(card.due) : "Vence " + fmtBr(card.due)}
                    </span>
                  )}
                </article>
              </div>
            ))}
            <div
              className={"kanban-drop end" + (dropOn === "end:" + dropPrefix + col.id ? " on" : "")}
              onDragOver={(e) => { e.stopPropagation(); allowDrop(e, "end:" + dropPrefix + col.id, col.id); }}
              onDrop={(e) => { e.stopPropagation(); dropCard(e, col.id, cards, cards.length); }}
            />
          </div>
        </section>
      </div>
    );
  }

  return (
    <div className="kanban">
      {err && <p className="err">{err}</p>}
      <div className="kanban-toolbar">
        <button type="button" className="btn primary" disabled={busy} onClick={addColumn}>+ Coluna</button>
        <span className="push" />
        <div className="kanban-view" role="tablist" aria-label="modo de exibição do quadro">
          <button type="button" role="tab" aria-selected={!groupByProject}
            className={"chip" + (!groupByProject ? " sel" : "")}
            onClick={() => setGroupByProject(false)}>Por coluna</button>
          <button type="button" role="tab" aria-selected={groupByProject}
            className={"chip" + (groupByProject ? " sel" : "")}
            onClick={() => setGroupByProject(true)}>Por projeto</button>
        </div>
      </div>
      {(projects.length > 0 || hasUnprojected) && (
        <div className="kanban-chips" role="tablist" aria-label="filtrar por projeto">
          <button type="button" role="tab" aria-selected={projectFilter == null}
            className={"chip" + (projectFilter == null ? " sel" : "")}
            onClick={() => setProjectFilter(null)}>todos</button>
          {projects.map((p) => (
            <button key={p} type="button" role="tab" aria-selected={projectFilter === p}
              className={"chip" + (projectFilter === p ? " sel" : "")}
              onClick={() => setProjectFilter(p)}>{p}</button>
          ))}
          {hasUnprojected && (
            <button type="button" role="tab" aria-selected={projectFilter === ""}
              className={"chip" + (projectFilter === "" ? " sel" : "")}
              onClick={() => setProjectFilter("")}>sem projeto</button>
          )}
        </div>
      )}
      {groupByProject ? (
        <div className="kanban-projects">
          {sections.map((proj) => (
            <section key={proj || "sem"} className="kanban-project-section" aria-label={proj || "sem projeto"}>
              <h3 className="kanban-project-title">{proj || "Sem projeto"}</h3>
              <div className="kanban-board">
                {board.columns.map((col, colIndex) =>
                  renderColumn(col, cardsOf(col.id).filter((c) => (c.project ?? "") === proj), colIndex, (proj || "sem") + ":", false),
                )}
              </div>
            </section>
          ))}
        </div>
      ) : (
        <div className="kanban-board">
          {board.columns.map((col, colIndex) => renderColumn(col, cardsOf(col.id), colIndex, "", true))}
          <div
            className={"kanban-column-drop end" + (dropOn === "col-end" ? " on" : "")}
            onDragOver={(e) => allowColumnDrop(e, "col-end")}
            onDrop={(e) => dropColumn(e, board.columns.length)}
          />
        </div>
      )}

      {editing && (
        <div className="overlay" role="presentation" onClick={() => setEditing(null)}>
          <div className="dialog kanban-dialog" role="dialog" aria-modal="true" aria-label="Editar cartão" onClick={(e) => e.stopPropagation()}>
            <h3>Editar cartão</h3>
            <label className="field">
              Título
              <input value={draftTitle} onChange={(e) => setDraftTitle(e.target.value)} />
            </label>
            <label className="field">
              Descrição
              <textarea rows={6} value={draftBody} onChange={(e) => setDraftBody(e.target.value)} />
            </label>
            <label className="field">
              O que foi feito
              <textarea rows={5} value={draftDone} onChange={(e) => setDraftDone(e.target.value)} placeholder="Opcional" />
            </label>
            <label className="field">
              Vencimento
              <input type="date" value={draftDue} onChange={(e) => setDraftDue(e.target.value)} />
            </label>
            <label className="field">
              Projeto
              <input value={draftProject} onChange={(e) => setDraftProject(e.target.value)} placeholder="Opcional, ex.: raptor" maxLength={60} />
            </label>
            <KanbanAttachments cardId={editing.id} busy={busy} onError={setErr} />
            <BlockPanel
              card={editing}
              canBlock={!doneColumn(board.columns.find((c) => c.id === editing.columnId)?.name ?? "")}
              kind={blockKind}
              reason={blockReason}
              busy={busy}
              openTickets={openTickets}
              linkedTickets={linkedTickets}
              choice={ticketChoice}
              newTicket={newTicket}
              linkTicketId={linkTicketId}
              onKind={(k) => {
                setBlockKind(k);
                if (k !== "chamado") setTicketChoice("");
              }}
              onReason={setBlockReason}
              onChoice={setTicketChoice}
              onNewTicket={setNewTicket}
              onLinkTicket={setLinkTicketId}
              onBlock={blockCard}
              onUnblock={unblockCard}
              onLinkNow={(id) => void linkExistingNow(id)}
            />
            <div className="dialog-actions">
              <button type="button" className="btn danger" disabled={busy} onClick={removeCard}>Apagar</button>
              <span className="push" />
              <button type="button" className="btn" onClick={() => setEditing(null)}>Fechar</button>
              <button type="button" className="btn primary" disabled={busy} onClick={saveCard}>Salvar</button>
            </div>
          </div>
        </div>
      )}
    </div>
  );
}

function BlockPanel({
  card, canBlock, kind, reason, busy, openTickets, linkedTickets, choice, newTicket, linkTicketId,
  onKind, onReason, onChoice, onNewTicket, onLinkTicket, onBlock, onUnblock, onLinkNow,
}: {
  card: KanbanCard;
  canBlock: boolean;
  kind: string;
  reason: string;
  busy: boolean;
  openTickets: SupportTicket[];
  linkedTickets: SupportTicket[];
  choice: string;
  newTicket: { code: string; title: string; url: string; system: string };
  linkTicketId: string;
  onKind: (kind: string) => void;
  onReason: (reason: string) => void;
  onChoice: (choice: string) => void;
  onNewTicket: (value: { code: string; title: string; url: string; system: string }) => void;
  onLinkTicket: (id: string) => void;
  onBlock: () => void;
  onUnblock: () => void;
  onLinkNow: (id: number) => void;
}) {
  const open = card.blocks.find((b) => !b.cleared);
  if (!canBlock && card.blocks.length === 0 && linkedTickets.length === 0) return null;
  const unlinkedOpen = openTickets.filter((t) => t.kanbanCardId !== card.id);
  const blocked = card.blocked;
  return (
    <div className="kanban-history">
      {open && (
        <p className="kanban-block">Bloqueado — {open.kindLabel}: {open.reason}. Não pode ir para Feito.</p>
      )}
      {canBlock && !open && (
        <>
          <label className="field">
            Tipo de bloqueio
            <select value={kind} onChange={(e) => onKind(e.target.value)}>
              {KANBAN_BLOCK_KINDS.map((item) => (
                <option key={item.id} value={item.id}>{item.label}</option>
              ))}
            </select>
          </label>
          <label className="field">
            Motivo
            <textarea rows={3} value={reason} onChange={(e) => onReason(e.target.value)} placeholder="Por que o cartão está parado" />
          </label>
          {kind === "chamado" && (
            <>
              <label className="field">
                Chamado vinculado ao bloqueio
                <select value={choice} onChange={(e) => onChoice(e.target.value)}>
                  <option value="">Nenhum</option>
                  <option value="new">Criar novo chamado…</option>
                  {openTickets.map((t) => (
                    <option key={t.id} value={String(t.id)}>
                      {t.code ? `#${t.code}` : `#${t.id}`} — {t.title}
                    </option>
                  ))}
                </select>
              </label>
              {choice === "new" && (
                <div className="field">
                  <span>Novo chamado</span>
                  <input
                    placeholder="Título *"
                    value={newTicket.title}
                    onChange={(e) => onNewTicket({ ...newTicket, title: e.target.value })}
                  />
                  <input
                    placeholder="Link (URL) *"
                    value={newTicket.url}
                    onChange={(e) => onNewTicket({ ...newTicket, url: e.target.value })}
                  />
                  <input
                    placeholder="Código (opcional, ex.: SUP-123)"
                    value={newTicket.code}
                    onChange={(e) => onNewTicket({ ...newTicket, code: e.target.value })}
                  />
                  <input
                    placeholder="Sistema/categoria (opcional)"
                    value={newTicket.system}
                    onChange={(e) => onNewTicket({ ...newTicket, system: e.target.value })}
                  />
                </div>
              )}
            </>
          )}
          <button
            type="button"
            className="btn danger"
            disabled={
              busy
              || !reason.trim()
              || (kind === "chamado" && choice === "new" && (!newTicket.title.trim() || !newTicket.url.trim()))
              || (kind === "chamado" && choice !== "" && choice !== "new" && !choice)
            }
            onClick={onBlock}
          >
            {kind === "chamado" && choice ? "Bloquear e vincular chamado" : "Bloquear"}
          </button>
        </>
      )}
      {open && (
        <button type="button" className="btn" disabled={busy} onClick={onUnblock}>Desbloquear</button>
      )}
      {(blocked || linkedTickets.length > 0) && (
        <div className="kanban-tickets">
          <h4>Chamados vinculados</h4>
          {linkedTickets.length === 0 && <p>Nenhum chamado vinculado.</p>}
          {linkedTickets.map((t) => (
            <div key={t.id} className="kanban-ticket-item">
              <Link to="/chamados">
                {t.code ? `#${t.code}` : `#${t.id}`} — {t.title}
              </Link>
              <small>{t.statusLabel}</small>
            </div>
          ))}
          {blocked && unlinkedOpen.length > 0 && (
            <div className="field">
              <span>Vincular outro chamado</span>
              <select value={linkTicketId} onChange={(e) => onLinkTicket(e.target.value)}>
                <option value="">— selecionar —</option>
                {unlinkedOpen.map((t) => (
                  <option key={t.id} value={String(t.id)}>
                    {t.code ? `#${t.code}` : `#${t.id}`} — {t.title}
                  </option>
                ))}
              </select>
              <button
                type="button"
                className="btn"
                disabled={busy || !linkTicketId}
                onClick={() => onLinkNow(Number(linkTicketId))}
              >
                Vincular
              </button>
            </div>
          )}
          <Link to="/chamados" className="link">Ver todos os chamados</Link>
        </div>
      )}
      {card.blocks.length > 0 && (
        <>
          <h4>Histórico de bloqueios</h4>
          <ul>
            {card.blocks.map((b) => (
              <li key={b.id}>
                {b.kindLabel}: {b.reason}
                <small>{b.cleared ? `${b.crea} – ${b.cleared}` : `${b.crea} · bloqueado`}</small>
              </li>
            ))}
          </ul>
        </>
      )}
    </div>
  );
}
