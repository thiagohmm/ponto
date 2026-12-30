import { cleanup, fireEvent, render, screen } from "@testing-library/react";
import { MemoryRouter, Route, Routes, useNavigate } from "react-router-dom";
import { afterEach, beforeEach, expect, it, vi } from "vitest";
import { RegistrosPage } from "../src/pages/Registros";
import type { Bank, DayInfo, Entry, EntryList, Home } from "../src/types";

vi.mock("../src/Company", () => ({
  useCompany: () => ({ active: { id: 1 }, reload: async () => {} }),
}));

const homeMock = vi.fn();
const entriesMock = vi.fn();
const entriesRangeMock = vi.fn();
const bankMock = vi.fn();
const dayMock = vi.fn();

vi.mock("../src/api", () => ({
  api: {
    home: (...args: unknown[]) => homeMock(...args),
    entries: (...args: unknown[]) => entriesMock(...args),
    entriesRange: (...args: unknown[]) => entriesRangeMock(...args),
    bank: (...args: unknown[]) => bankMock(...args),
    day: (...args: unknown[]) => dayMock(...args),
    remove: vi.fn(),
    setFalta: vi.fn(),
    setNormal: vi.fn(),
  },
}));

const entry = (over: Partial<Entry> = {}): Entry => ({
  id: 1, dia: "10/03/2026", diaIso: "2026-03-10", d3: "ter", off: "",
  tin: "09:00", tout: "12:00", just: "GMUD na linha", crea: "2026-03-10 09:00",
  dur: "3:00", hours: "3.00", open: false, closed: true, note: false, ...over,
});

const list = (entries: Entry[], over: Partial<EntryList> = {}): EntryList => ({
  total: entries.length, shown: entries.length, skip: 0, mins: 0, dur: "0:00",
  hours: "0.00", open: 0, overtime: 0, faltas: [], normais: [], entries, ...over,
});

const home = (): Home => ({
  who: "Eu", company: "ACME", companyId: 1, records: 1, monthMins: 480,
  monthLabel: "março", monthHours: "8.00", saldo: "0:00", saldoMins: 0,
  planLabel: "", bankNeg: false, open: 0, openSince: "", db: "ponto",
  min: "", max: "", from: "", to: "",
  bankPeriod: "continuous", bankPeriodLabel: "Contínuo", bankBlockLabel: "",
  bankFrom: "", bankTo: "",
});

const bank = (): Bank => ({
  ym: "2026-03", saldo: "0:00", saldoMins: 0, dailyMins: 0, toleranceMins: 5, remaining: 0,
  planMins: 0, planLabel: "", neg: false, days: [], periods: [],
  period: "continuous", periodLabel: "Contínuo", blockLabel: "", from: "", to: "",
});

const dayInfo = (): DayInfo => ({
  dia: "hoje", diaIso: "2026-03-10", d3: "ter", holiday: "", falta: false,
  normal: false, lastOut: "", open: [], entries: [],
});

beforeEach(() => {
  homeMock.mockResolvedValue(home());
  entriesRangeMock.mockResolvedValue(list([entry()]));
  entriesMock.mockResolvedValue(list([]));
  bankMock.mockResolvedValue(bank());
  dayMock.mockResolvedValue(dayInfo());
});

afterEach(() => {
  cleanup();
  vi.clearAllMocks();
});

function renderAt(route = "/registros") {
  return render(
    <MemoryRouter initialEntries={[route]}>
      <Routes>
        <Route path="/registros" element={<RegistrosPage />} />
      </Routes>
    </MemoryRouter>,
  );
}

function searchBox(): HTMLInputElement {
  return screen.getByPlaceholderText("Ex.: atestado");
}

it("mount loads the current month range, not an all-days search", async () => {
  renderAt();
  expect(await screen.findByText("GMUD na linha")).toBeTruthy();
  expect(entriesRangeMock).toHaveBeenCalledTimes(1);
  const [from] = entriesRangeMock.mock.calls[0];
  expect(from).toMatch(/^\d{4}-\d{2}-01$/);
  expect(entriesMock).not.toHaveBeenCalled();
});

it("typing searches every day and highlights the matched terms", async () => {
  entriesMock.mockResolvedValue(list([
    entry({ id: 7, just: "Gmud na linha 3" }),
    entry({ id: 8, dia: "11/03/2026", diaIso: "2026-03-11", d3: "qua", just: "GMUD manutenção" }),
  ]));
  renderAt();
  await screen.findByText("GMUD na linha");

  fireEvent.change(searchBox(), { target: { value: "gmud" } });
  fireEvent.keyDown(searchBox(), { key: "Enter" });

  await vi.waitFor(() => expect(entriesMock).toHaveBeenCalledWith({ q: "gmud", dia: "", n: 500 }));
  expect(await screen.findByText(/em todos os dias/)).toBeTruthy();
  // Every match, across different days, with the day header of each group.
  expect(await screen.findByText("Gmud")).toBeTruthy();
  expect(screen.getByText("GMUD")).toBeTruthy();
  expect(screen.getByText("10/03/2026")).toBeTruthy();
  expect(screen.getByText("11/03/2026")).toBeTruthy();
});

it("the search box debounces before querying", async () => {
  entriesMock.mockResolvedValue(list([entry({ just: "gmud qualquer" })]));
  renderAt();
  await screen.findByText("GMUD na linha");

  fireEvent.change(searchBox(), { target: { value: "gmud" } });
  expect(entriesMock).not.toHaveBeenCalled();
  await vi.waitFor(() => expect(entriesMock).toHaveBeenCalledTimes(1));
  expect(entriesMock).toHaveBeenCalledWith({ q: "gmud", dia: "", n: 500 });
});

it("restringir ao período queries the month range with the query", async () => {
  entriesMock.mockResolvedValue(list([entry({ just: "gmud aqui" })]));
  renderAt();
  await screen.findByText("GMUD na linha");
  fireEvent.change(searchBox(), { target: { value: "gmud" } });
  fireEvent.keyDown(searchBox(), { key: "Enter" });
  await vi.waitFor(() => expect(entriesMock).toHaveBeenCalledTimes(1));

  const restrictBtn = await screen.findByRole("button", { name: "Restringir ao período" });
  fireEvent.click(restrictBtn);
  await vi.waitFor(() => expect(entriesRangeMock).toHaveBeenCalledTimes(2));
  const last = entriesRangeMock.mock.calls[1];
  expect(last[3]).toBe("gmud");
  expect(await screen.findByText(/restrita ao período/)).toBeTruthy();
});

it("a deep link with dia and entry filters the day and focuses the row", async () => {
  entriesMock.mockResolvedValue(list([
    entry({ id: 5, just: "GMUD alvo" }),
    entry({ id: 6, just: "outra linha" }),
  ]));
  renderAt("/registros?dia=2026-03-10&entry=5&q=gmud");
  // The matched term is split into a <mark>, so wait for the row itself.
  await vi.waitFor(() => expect(document.getElementById("registro-5")).toBeTruthy());
  expect(entriesMock).toHaveBeenCalledWith({ q: "gmud", dia: "2026-03-10", n: 500 });
  const row = document.getElementById("registro-5");
  expect(row?.className).toContain("entry-focus");
  expect(row?.querySelector("mark.search-hl")?.textContent).toBe("GMUD");
});

function GoDeepLink() {
  const nav = useNavigate();
  return <button onClick={() => nav("/registros?dia=2026-03-10&entry=5&q=gmud")}>ir ao deep link</button>;
}

it("a deep link arriving while already mounted reloads the day and focuses the row", async () => {
  entriesMock.mockResolvedValue(list([
    entry({ id: 5, just: "GMUD alvo" }),
    entry({ id: 6, just: "outra linha" }),
  ]));
  render(
    <MemoryRouter initialEntries={["/registros"]}>
      <Routes>
        <Route path="/registros" element={<><RegistrosPage /><GoDeepLink /></>} />
      </Routes>
    </MemoryRouter>,
  );
  await screen.findByText("GMUD na linha"); // mount shows the month range
  fireEvent.click(screen.getByRole("button", { name: "ir ao deep link" }));
  await vi.waitFor(() => expect(entriesMock).toHaveBeenCalledWith({ q: "gmud", dia: "2026-03-10", n: 500 }));
  await vi.waitFor(() => expect(document.getElementById("registro-5")?.className).toContain("entry-focus"));
});

it("limpar filtros goes back to the month range without the query", async () => {
  entriesMock.mockResolvedValue(list([entry({ just: "gmud aqui" })]));
  renderAt();
  await screen.findByText("GMUD na linha");
  fireEvent.change(searchBox(), { target: { value: "gmud" } });
  fireEvent.keyDown(searchBox(), { key: "Enter" });
  await vi.waitFor(() => expect(entriesMock).toHaveBeenCalledTimes(1));

  fireEvent.click(screen.getByRole("button", { name: "Limpar filtros" }));
  await vi.waitFor(() => expect(entriesRangeMock).toHaveBeenCalledTimes(2));
  const last = entriesRangeMock.mock.calls[1];
  expect(last[3]).toBe("");
  expect(screen.queryByText(/em todos os dias/)).toBeNull();
});
