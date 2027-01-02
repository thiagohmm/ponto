import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { cleanup, render, screen, waitFor } from "@testing-library/react";
import { MemoryRouter } from "react-router-dom";
import { api } from "../src/api";
import { Dashboard } from "../src/pages/Dashboard";
import type { Bank, Home, KanbanBoard } from "../src/types";

vi.mock("../src/api", () => ({
  api: {
    kanban: vi.fn(),
    notes: vi.fn(),
    entries: vi.fn(),
    alerts: vi.fn(),
  },
  selectApiCompany: vi.fn(),
}));

vi.mock("../src/Company", () => ({
  useCompany: () => ({ active: { id: 11, name: "Acme" }, companies: [{ id: 11, name: "Acme" }], reload: vi.fn(), select: vi.fn() }),
  CompanyBar: () => null,
}));

function iso(d: Date) {
  return d.getFullYear() + "-" + String(d.getMonth() + 1).padStart(2, "0") + "-" + String(d.getDate()).padStart(2, "0");
}

const today = new Date();
const yesterday = new Date(today); yesterday.setDate(yesterday.getDate() - 1);
const twoDaysAgo = new Date(today); twoDaysAgo.setDate(twoDaysAgo.getDate() - 2);

function homeFixture(saldoMins = 60): Home {
  return {
    who: "ana", company: "Acme", companyId: 11, records: 20,
    monthMins: 3600, monthLabel: "dezembro/2026", monthHours: "60.00",
    saldo: "+1:00", saldoMins, planLabel: "30 min a menos/dia", bankNeg: false,
    open: 0, openSince: "", db: "", min: "", max: "", from: "", to: "",
    bankPeriod: "monthly", bankPeriodLabel: "Mensal", bankBlockLabel: "dez/26",
    bankFrom: "2026-12-01", bankTo: "2026-12-31",
  };
}

function bankFixture(): Bank {
  const days = [
    { dia: "", diaIso: iso(twoDaysAgo), d3: "", mins: 420, dur: "7:00", hours: "7.00", falta: false, normal: false, kind: "work" },
    { dia: "", diaIso: iso(yesterday), d3: "", mins: 480, dur: "8:00", hours: "8.00", falta: false, normal: false, kind: "work" },
    { dia: "", diaIso: iso(today), d3: "", mins: 240, dur: "4:00", hours: "4.00", falta: false, normal: false, kind: "work" },
  ];
  return {
    ym: iso(today).slice(0, 7), saldo: "+1:00", saldoMins: 60, dailyMins: 480, toleranceMins: 5,
    remaining: 10, planMins: -6, planLabel: "30 min a menos/dia", neg: false,
    days, periods: [],
    period: "monthly", periodLabel: "Mensal", blockLabel: "dez/26",
    from: "2026-12-01", to: "2026-12-31",
  };
}

function boardFixture(): KanbanBoard {
  const crea = "2026-12-01T10:00:00";
  return {
    columns: [
      { id: 1, name: "A fazer", position: 0, crea },
      { id: 2, name: "Em andamento", position: 1, crea },
      { id: 3, name: "Feito", position: 2, crea },
    ],
    cards: [
      { id: 1, columnId: 1, title: "Tarefa um", body: "", done: "", due: "", project: "", position: 0, revision: 1, crea, upd: "2026-12-02T09:00:00", blocked: false, blocks: [] },
      { id: 2, columnId: 2, title: "Tarefa dois", body: "", done: "", due: "", project: "", position: 0, revision: 1, crea, upd: "2026-12-02T08:00:00", blocked: true, blocks: [
        { id: 1, cardId: 2, kind: "dependencia", kindLabel: "Dependência", reason: "aguardando API", crea: "2026-12-02T08:00:00", cleared: "" },
      ] },
      { id: 3, columnId: 3, title: "Tarefa três", body: "", done: "2026-12-01", due: "", project: "", position: 0, revision: 1, crea, upd: "2026-12-02T07:00:00", blocked: false, blocks: [] },
    ],
  };
}

function renderDash() {
  return render(
    <MemoryRouter>
      <Dashboard home={homeFixture()} bank={bankFixture()} />
    </MemoryRouter>,
  );
}

describe("Dashboard", () => {
  beforeEach(() => {
    vi.mocked(api.kanban).mockResolvedValue(boardFixture());
    vi.mocked(api.notes).mockResolvedValue({ total: 1, notes: [], folders: [], tags: [] });
    vi.mocked(api.entries).mockResolvedValue({ total: 0, shown: 0, skip: 0, mins: 0, dur: "0:00", hours: "0.00", open: 0, overtime: 0, faltas: [], normais: [], entries: [] });
    vi.mocked(api.alerts).mockResolvedValue({ alerts: [], settings: { ticketDays: 7, cardStuckDays: 14, blockDays: 3 } });
  });

  afterEach(() => cleanup());

  it("mostra KPIs de horas, saldo, pendências, bloqueios e previsão", async () => {
    renderDash();
    expect(screen.getByText("60.00 h")).toBeTruthy();
    expect(screen.getAllByText("+1:00").length).toBeGreaterThan(0);
    expect(screen.getAllByText("Tarefas pendentes").length).toBeGreaterThan(0);
    expect((await screen.findAllByText("Bloqueios ativos")).length).toBeGreaterThan(0);
    expect(screen.getByText(/ritmo/)).toBeTruthy();
  });

  it("lista tarefas pendentes (exceto 'feito') e bloqueios ativos", async () => {
    renderDash();
    expect(await screen.findByText("Tarefa um")).toBeTruthy();
    expect(screen.getAllByText("Tarefa dois").length).toBeGreaterThan(0);
    expect(screen.queryByText("Tarefa três")).toBeNull();
    expect(screen.getByText(/aguardando API/)).toBeTruthy();
    expect(screen.getByText("Dependência")).toBeTruthy();
  });

  it("lista os 5 alertas mais severos com rota e tag de severidade", async () => {
    vi.mocked(api.alerts).mockResolvedValue({
      alerts: [
        { key: "balance-negative", kind: "balance-negative", severity: "alta", title: "Saldo negativo", detail: "-1:30 no mês", route: "/soma", when: "2026-12-19 10:00:00.000" },
        { key: "ticket-old:3", kind: "ticket-old", severity: "media", title: "Chamado #3 parado", detail: "Aberto há 9 dias (status aberto)", route: "/chamados?ticket=3", when: "2026-12-10 09:00:00.000" },
      ],
      settings: { ticketDays: 7, cardStuckDays: 14, blockDays: 3 },
    });
    renderDash();
    expect(await screen.findByText("Saldo negativo")).toBeTruthy();
    expect(screen.getByText("Chamado #3 parado")).toBeTruthy();
    expect(screen.getByText("alta")).toBeTruthy();
    expect(screen.getByText("media")).toBeTruthy();
  });

  it("mostra estado vazio quando não há pendências nem bloqueios", async () => {
    const doneBoard: KanbanBoard = {
      columns: boardFixture().columns,
      cards: boardFixture().cards.map((c) => ({ ...c, columnId: 3, blocked: false, blocks: [] })),
    };
    vi.mocked(api.kanban).mockResolvedValue(doneBoard);
    renderDash();
    expect(await screen.findByText(/Sem pendências/)).toBeTruthy();
    expect((await screen.findAllByText(/Nenhum bloqueio/)).length).toBeGreaterThan(0);
  });
});
