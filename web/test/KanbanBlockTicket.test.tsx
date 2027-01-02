import { cleanup, fireEvent, render, screen, waitFor } from "@testing-library/react";
import { MemoryRouter } from "react-router-dom";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { api } from "../src/api";
import { KanbanPage } from "../src/pages/Kanban";
import type { KanbanBoard, SupportTicket, SupportTicketList } from "../src/types";

const crea = "2026-12-01T10:00:00";

function boardFixture(): KanbanBoard {
  return {
    columns: [
      { id: 1, name: "A fazer", position: 0, crea },
      { id: 2, name: "Em andamento", position: 1, crea },
      { id: 3, name: "Feito", position: 2, crea },
    ],
    cards: [
      { id: 1, columnId: 1, title: "Tarefa um", body: "", done: "", due: "", project: "", position: 0, revision: 1, crea, upd: crea, blocked: false, blocks: [] },
    ],
  };
}

function blockedCard(overrides: Partial<KanbanBoard["cards"][number]> = {}) {
  return {
    id: 1, columnId: 1, title: "Tarefa um", body: "", done: "", due: "", project: "", position: 0, revision: 2, crea, upd: "2026-12-03T12:00:00",
    blocked: true,
    blocks: [
      { id: 1, cardId: 1, kind: "chamado", kindLabel: "Chamado", reason: "bug no backend", crea: "2026-12-03T12:00:00", cleared: "" },
    ],
    ...overrides,
  };
}

function makeTicket(overrides: Partial<SupportTicket> = {}): SupportTicket {
  return {
    id: 7,
    code: "INC-77",
    title: "Erro no deploy",
    url: "https://suporte.empresa.com/INC-77",
    status: "aberto",
    statusLabel: "Aberto",
    system: "Jira",
    openedAt: "2026-12-03",
    openedAtBr: "03/12/2026",
    notes: "",
    noteId: null,
    noteTitle: "",
    kanbanCardId: null,
    kanbanCardTitle: "",
    revision: 1,
    crea: "2026-12-03 10:00",
    upd: "2026-12-03 10:00",
    ...overrides,
  };
}

function makeList(tickets: SupportTicket[]): SupportTicketList {
  const counts: Record<string, number> = { total: tickets.length, aberto: 0, em_andamento: 0, aguardando: 0, resolvido: 0, fechado: 0 };
  for (const t of tickets) counts[t.status] = (counts[t.status] ?? 0) + 1;
  return {
    tickets,
    systems: Array.from(new Set(tickets.map((t) => t.system).filter(Boolean))),
    counts,
  };
}

function renderBoard() {
  return render(
    <MemoryRouter>
      <KanbanPage />
    </MemoryRouter>,
  );
}

async function openCard(title = "Tarefa um") {
  fireEvent.click(await screen.findByText(title));
  return screen.findByRole("dialog", { name: "Editar cartão" });
}

describe("Kanban bloqueio com chamado", () => {
  beforeEach(() => {
    vi.restoreAllMocks();
    vi.spyOn(api, "kanban").mockResolvedValue(boardFixture());
    vi.spyOn(api, "kanbanFiles").mockResolvedValue({ files: [] });
  });
  afterEach(() => {
    cleanup();
  });

  it("blocks with kind chamado and links an existing ticket", async () => {
    const ticket = makeTicket();
    const linked = makeTicket({ kanbanCardId: 1, kanbanCardTitle: "Tarefa um", revision: 2 });

    const ticketsSpy = vi.spyOn(api, "tickets")
      .mockResolvedValueOnce(makeList([ticket]))
      .mockResolvedValueOnce(makeList([linked]));
    const blockSpy = vi.spyOn(api, "blockKanbanCard").mockResolvedValue(blockedCard());
    const updateSpy = vi.spyOn(api, "updateTicket").mockResolvedValue(linked);
    const createSpy = vi.spyOn(api, "createTicket").mockResolvedValue(ticket);

    renderBoard();
    await openCard();

    // open dialog: tickets fetched
    expect(await screen.findByLabelText("Tipo de bloqueio")).toBeTruthy();

    fireEvent.change(screen.getByLabelText("Tipo de bloqueio"), { target: { value: "chamado" } });

    // choose existing ticket
    const linkedSelect = screen.getByLabelText("Chamado vinculado ao bloqueio");
    fireEvent.change(linkedSelect, { target: { value: "7" } });

    // fill reason
    fireEvent.change(screen.getByLabelText("Motivo"), { target: { value: "bug no backend" } });

    fireEvent.click(screen.getByRole("button", { name: "Bloquear e vincular chamado" }));

    await waitFor(() => {
      expect(blockSpy).toHaveBeenCalledWith(1, { kind: "chamado", reason: "bug no backend" });
    });
    await waitFor(() => {
      expect(updateSpy).toHaveBeenCalledWith(7, expect.objectContaining({ kanbanCardId: 1, revision: 1 }));
    });
    expect(createSpy).not.toHaveBeenCalled();
    // after link, tickets refreshed and linked section shows the ticket
    await waitFor(() => {
      expect(screen.getByText(/INC-77/)).toBeTruthy();
    });
    expect(ticketsSpy).toHaveBeenCalledTimes(2);
  });

  it("blocks with kind chamado and creates a new ticket", async () => {
    const created = makeTicket({ id: 8, code: "INC-88", title: "Nova falha", url: "https://suporte.empresa.com/INC-88", revision: 1 });

    vi.spyOn(api, "tickets")
      .mockResolvedValueOnce(makeList([]))
      .mockResolvedValueOnce(makeList([created]));
    const blockSpy = vi.spyOn(api, "blockKanbanCard").mockResolvedValue(blockedCard());
    const createSpy = vi.spyOn(api, "createTicket").mockResolvedValue(created);

    renderBoard();
    await openCard();
    await screen.findByLabelText("Tipo de bloqueio");

    fireEvent.change(screen.getByLabelText("Tipo de bloqueio"), { target: { value: "chamado" } });
    fireEvent.change(screen.getByLabelText("Chamado vinculado ao bloqueio"), { target: { value: "new" } });

    fireEvent.change(screen.getByPlaceholderText("Título *"), { target: { value: "Nova falha" } });
    fireEvent.change(screen.getByPlaceholderText("Link (URL) *"), { target: { value: "https://suporte.empresa.com/INC-88" } });

    fireEvent.change(screen.getByLabelText("Motivo"), { target: { value: "bug no backend" } });
    fireEvent.click(screen.getByRole("button", { name: "Bloquear e vincular chamado" }));

    await waitFor(() => {
      expect(blockSpy).toHaveBeenCalledWith(1, { kind: "chamado", reason: "bug no backend" });
    });
    await waitFor(() => {
      expect(createSpy).toHaveBeenCalledWith(expect.objectContaining({
        title: "Nova falha",
        url: "https://suporte.empresa.com/INC-88",
        status: "aberto",
        kanbanCardId: 1,
      }));
    });
  });

  it("blocks with another kind without the ticket UI", async () => {
    const blockSpy = vi.spyOn(api, "blockKanbanCard").mockResolvedValue(blockedCard({ blocks: [
      { id: 2, cardId: 1, kind: "tecnico", kindLabel: "Impedimento técnico", reason: "instabilidade", crea: "2026-12-03T12:00:00", cleared: "" },
    ] }));
    const createSpy = vi.spyOn(api, "createTicket").mockResolvedValue(makeTicket());
    const updateSpy = vi.spyOn(api, "updateTicket").mockResolvedValue(makeTicket());

    renderBoard();
    await openCard();
    await screen.findByLabelText("Tipo de bloqueio");

    fireEvent.change(screen.getByLabelText("Tipo de bloqueio"), { target: { value: "tecnico" } });

    expect(screen.queryByLabelText("Chamado vinculado ao bloqueio")).toBeNull();

    fireEvent.change(screen.getByLabelText("Motivo"), { target: { value: "instabilidade" } });
    fireEvent.click(screen.getByRole("button", { name: "Bloquear" }));

    await waitFor(() => {
      expect(blockSpy).toHaveBeenCalledWith(1, { kind: "tecnico", reason: "instabilidade" });
    });
    expect(createSpy).not.toHaveBeenCalled();
    expect(updateSpy).not.toHaveBeenCalled();
  });

  it("blocks with kind chamado and no ticket selected without creating any ticket", async () => {
    const blockSpy = vi.spyOn(api, "blockKanbanCard").mockResolvedValue(blockedCard());
    const createSpy = vi.spyOn(api, "createTicket").mockResolvedValue(makeTicket());
    const updateSpy = vi.spyOn(api, "updateTicket").mockResolvedValue(makeTicket());

    renderBoard();
    await openCard();
    await screen.findByLabelText("Tipo de bloqueio");

    fireEvent.change(screen.getByLabelText("Tipo de bloqueio"), { target: { value: "chamado" } });
    expect(screen.getByLabelText("Chamado vinculado ao bloqueio")).toBeTruthy();

    fireEvent.change(screen.getByLabelText("Motivo"), { target: { value: "bug no backend" } });
    fireEvent.click(screen.getByRole("button", { name: "Bloquear" }));

    await waitFor(() => {
      expect(blockSpy).toHaveBeenCalledWith(1, { kind: "chamado", reason: "bug no backend" });
    });
    expect(createSpy).not.toHaveBeenCalled();
    expect(updateSpy).not.toHaveBeenCalled();
  });
});
