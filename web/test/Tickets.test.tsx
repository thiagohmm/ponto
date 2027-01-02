import { cleanup, fireEvent, render, screen, waitFor } from "@testing-library/react";
import { MemoryRouter } from "react-router-dom";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { api } from "../src/api";
import { TicketsPage } from "../src/pages/Tickets";
import type { SupportTicket, SupportTicketList } from "../src/types";

function makeTicket(overrides: Partial<SupportTicket> = {}): SupportTicket {
  return {
    id: 1,
    code: "INC-123",
    title: "Erro no login SSO",
    url: "https://suporte.empresa.com/INC-123",
    status: "aberto",
    statusLabel: "Aberto",
    system: "Jira",
    openedAt: "2026-12-03",
    openedAtBr: "03/12/2026",
    notes: "Aguardando time de IAM",
    noteId: 10,
    noteTitle: "Guia SSO",
    kanbanCardId: 20,
    kanbanCardTitle: "Acompanhar SSO",
    revision: 1,
    crea: "2026-12-03 10:00",
    upd: "2026-12-03 10:00",
    ...overrides,
  };
}

function makeList(tickets: SupportTicket[]): SupportTicketList {
  const counts: Record<string, number> = {
    total: tickets.length,
    aberto: 0,
    em_andamento: 0,
    aguardando: 0,
    resolvido: 0,
    fechado: 0,
  };
  for (const t of tickets) counts[t.status] = (counts[t.status] ?? 0) + 1;
  return {
    tickets,
    systems: Array.from(new Set(tickets.map((t) => t.system).filter(Boolean))),
    counts,
  };
}

describe("TicketsPage", () => {
  beforeEach(() => {
    vi.restoreAllMocks();
  });
  afterEach(() => {
    cleanup();
  });

  it("renders tickets with links to notes and kanban and updates status inline", async () => {
    const t1 = makeTicket();
    const t1Updated = makeTicket({ status: "resolvido", statusLabel: "Resolvido", revision: 2 });

    const ticketsSpy = vi.spyOn(api, "tickets")
      .mockResolvedValueOnce(makeList([t1]))
      .mockResolvedValueOnce(makeList([t1Updated]));
    const statusSpy = vi.spyOn(api, "updateTicketStatus").mockResolvedValue(t1Updated);

    render(
      <MemoryRouter>
        <TicketsPage />
      </MemoryRouter>,
    );

    expect(await screen.findByText("Erro no login SSO")).toBeTruthy();
    expect(screen.getByText("INC-123")).toBeTruthy();
    expect(screen.getByText("Nota: Guia SSO")).toBeTruthy();
    expect(screen.getByText("Kanban: Acompanhar SSO")).toBeTruthy();

    const select = screen.getByLabelText("Status de Erro no login SSO") as HTMLSelectElement;
    fireEvent.change(select, { target: { value: "resolvido" } });

    await waitFor(() => {
      expect(statusSpy).toHaveBeenCalledWith(1, { status: "resolvido", revision: 1 });
    });
    expect(ticketsSpy).toHaveBeenCalledTimes(2);
  });

  it("creates a new ticket with optional note and kanban card links", async () => {
    const created = makeTicket({
      id: 2,
      code: "REQ-99",
      title: "Liberar acesso VPN",
      url: "https://ti.empresa.com/REQ-99",
      system: "TI",
    });

    vi.spyOn(api, "tickets")
      .mockResolvedValueOnce(makeList([]))
      .mockResolvedValueOnce(makeList([created]));
    vi.spyOn(api, "notes").mockResolvedValue({
      total: 1,
      notes: [{ id: 10, title: "Guia SSO", body: "", crea: "", upd: "", revision: 1, folderId: null, tagIds: [] }],
      folders: [],
      tags: [],
    });
    vi.spyOn(api, "kanban").mockResolvedValue({
      columns: [],
      cards: [{
        id: 20, columnId: 1, title: "Acompanhar SSO", body: "", done: "", due: "", project: "",
        position: 0, revision: 1, crea: "", upd: "", blocked: false, blocks: [],
      }],
    });
    const createSpy = vi.spyOn(api, "createTicket").mockResolvedValue(created);

    render(
      <MemoryRouter>
        <TicketsPage />
      </MemoryRouter>,
    );

    expect(await screen.findByText("Nenhum chamado cadastrado nesta empresa.")).toBeTruthy();

    fireEvent.click(screen.getByText("+ Novo chamado"));
    await screen.findByText("Guia SSO");

    fireEvent.change(screen.getByPlaceholderText("ex: INC-1234"), { target: { value: "REQ-99" } });
    fireEvent.change(screen.getByPlaceholderText("Resumo curto do chamado"), { target: { value: "Liberar acesso VPN" } });
    fireEvent.change(screen.getByPlaceholderText("https://suporte.empresa.com/browse/INC-1234"), {
      target: { value: "https://ti.empresa.com/REQ-99" },
    });
    fireEvent.change(screen.getByPlaceholderText("ex: Jira, Zendesk, TI"), { target: { value: "TI" } });
    fireEvent.change(screen.getByLabelText("Vincular a Nota (opcional)"), { target: { value: "10" } });
    fireEvent.change(screen.getByLabelText("Vincular a Card do Kanban (opcional)"), { target: { value: "20" } });

    fireEvent.click(screen.getByText("Salvar chamado"));

    await waitFor(() => {
      expect(createSpy).toHaveBeenCalledWith(expect.objectContaining({
        code: "REQ-99",
        title: "Liberar acesso VPN",
        url: "https://ti.empresa.com/REQ-99",
        system: "TI",
        noteId: 10,
        kanbanCardId: 20,
      }));
    });
    expect(await screen.findByText("Liberar acesso VPN")).toBeTruthy();
  });
});
