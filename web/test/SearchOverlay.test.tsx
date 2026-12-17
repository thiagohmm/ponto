import { cleanup, fireEvent, render, screen, waitFor } from "@testing-library/react";
import { MemoryRouter, useNavigate } from "react-router-dom";
import { afterEach, describe, expect, it, vi } from "vitest";
import { api } from "../src/api";
import { SearchOverlay } from "../src/ui/SearchOverlay";
import type { Note, SearchHit, Snippet, SqlClientConnection, SupportTicket } from "../src/types";

vi.mock("react-router-dom", async (importOriginal) => {
  const actual = await importOriginal<typeof import("react-router-dom")>();
  return { ...actual, useNavigate: vi.fn() };
});

const note: Note = {
  revision: 1, id: 42, title: "Jornada de ontem", body: "Registrar horas extras",
  crea: "", upd: "", folderId: 1, tagIds: [],
};

const ticket: SupportTicket = {
  id: 7, code: "INC-7", title: "Falha no SSO", url: "https://suporte/inc-7", status: "aberto",
  statusLabel: "Aberto", system: "Jira", openedAt: "2026-05-01", openedAtBr: "01/05/2026",
  notes: "aguardando IAM", noteId: 1, noteTitle: "a", kanbanCardId: 2, kanbanCardTitle: "b",
  revision: 1, crea: "", upd: "",
};

const snippet: Snippet = { label: "Consultar jornadas", sql: "SELECT * FROM job" };
const connection: SqlClientConnection = { id: "c2", name: "Prod Oracle", type: "ORACLE", host: "10.0.0.5", port: 1521, database: "PESO", user: "system", environment: "PROD" };

const serverMatches: Record<string, SearchHit[]> = {
  jornada: [{ kind: "note", id: 42, title: "Nota ontem", subtitle: "", route: "/notas/42" }],
  "inc-7": [{ kind: "ticket", id: 7, title: "Falha no SSO", subtitle: "", route: "/chamados?ticket=7" }],
};

function spyApi() {
  vi.spyOn(api, "search").mockImplementation(async (q) => ({ hits: serverMatches[q.toLowerCase()] ?? [] }));
  vi.spyOn(api, "snippets").mockResolvedValue({ snippets: [snippet] });
  vi.spyOn(api, "getConnectionsBlob").mockResolvedValue({ connections: [connection], revision: 1, upd: "" });
  vi.spyOn(api, "httpClientCollection").mockResolvedValue({ items: [{ id: "r1", name: "Buscar usuarios", method: "GET", url: "https://api.exemplo.com/usuarios" }] } as never);
}

const navOf = () => vi.mocked(useNavigate);

const dialog = (container: HTMLElement) => container.querySelector('[role="dialog"]');

const open = () => fireEvent.keyDown(window, { key: "k", metaKey: true, bubbles: true, cancelable: true });

async function typeInto(query: string) {
  fireEvent.change(screen.getByRole("textbox"), { target: { value: query } });
}

describe("SearchOverlay", () => {
  afterEach(() => {
    cleanup();
    vi.restoreAllMocks();
  });

  it("opens on Cmd/Ctrl+K, shows templates when empty, and debounces the server call", async () => {
    navOf().mockReturnValue(vi.fn());
    spyApi();
    const { container } = render(<MemoryRouter><SearchOverlay/></MemoryRouter>);
    expect(dialog(container)).toBeNull();

    open();
    await waitFor(() => expect(dialog(container)).not.toBeNull());

    // SQL templates are browsable with an empty query.
    await waitFor(() => expect(screen.getByText("Consultar jornadas")).toBeTruthy());

    // Typing runs a debounced server search; the note row appears.
    await typeInto("jornada");
    await waitFor(() => expect(screen.getByText("Nota ontem")).toBeTruthy());
    expect(api.search).toHaveBeenCalledWith("jornada");
  });

  it("navigates to /notas/:id on a note selection", async () => {
    const nav = vi.fn();
    navOf().mockReturnValue(nav);
    spyApi();
    const { container } = render(<MemoryRouter><SearchOverlay/></MemoryRouter>);
    open();
    await waitFor(() => expect(dialog(container)).not.toBeNull());
    await typeInto("jornada");
    await waitFor(() => expect(screen.getByText("Nota ontem")).toBeTruthy());

    fireEvent.click(screen.getByText("Nota ontem"));
    await waitFor(() => expect(nav).toHaveBeenCalledWith("/notas/42"));
  });

  it("navigates to a ticket route on a ticket selection", async () => {
    const nav = vi.fn();
    navOf().mockReturnValue(nav);
    spyApi();
    const { container } = render(<MemoryRouter><SearchOverlay/></MemoryRouter>);
    open();
    await waitFor(() => expect(dialog(container)).not.toBeNull());
    await typeInto("inc-7");
    await waitFor(() => expect(screen.getByText("Falha no SSO")).toBeTruthy());

    fireEvent.click(screen.getByText("Falha no SSO"));
    await waitFor(() => expect(nav).toHaveBeenCalledWith("/chamados?ticket=7"));
  });

  it("navigates to a timesheet entry route on an entry selection", async () => {
    const nav = vi.fn();
    navOf().mockReturnValue(nav);
    spyApi();
    serverMatches["gmud"] = [{
      kind: "entry", id: 9, title: "05/01/2026 (seg) · GMUD na linha", subtitle: "09:00-10:00 · 1:00",
      route: "/registros?dia=2026-01-05&entry=9",
    }];
    const { container } = render(<MemoryRouter><SearchOverlay/></MemoryRouter>);
    open();
    await waitFor(() => expect(dialog(container)).not.toBeNull());
    await typeInto("gmud");
    await waitFor(() => expect(screen.getByText("05/01/2026 (seg) · GMUD na linha")).toBeTruthy());
    // "Registro" appears both as the group label and on the row badge.
    expect(screen.getAllByText("Registro").length).toBeGreaterThanOrEqual(2);
    expect(screen.getByText("09:00-10:00 · 1:00")).toBeTruthy();

    fireEvent.click(screen.getByText("05/01/2026 (seg) · GMUD na linha"));
    await waitFor(() => expect(nav).toHaveBeenCalledWith("/registros?dia=2026-01-05&entry=9"));
  });

  it("does not navigate for a connection — shows a local-client hint instead", async () => {
    const nav = vi.fn();
    navOf().mockReturnValue(nav);
    spyApi();
    const { container } = render(<MemoryRouter><SearchOverlay/></MemoryRouter>);
    open();
    await waitFor(() => expect(dialog(container)).not.toBeNull());
    await typeInto("oracle");
    await waitFor(() => expect(screen.getByText("Prod Oracle")).toBeTruthy());

    fireEvent.click(screen.getByText("Prod Oracle"));
    await waitFor(() => expect(screen.getByText("disponível no cliente local")).toBeTruthy());
    expect(nav).not.toHaveBeenCalled();
  });

  it("shows one HTTP hit per matching request and keeps it opaque", async () => {
    const nav = vi.fn();
    navOf().mockReturnValue(nav);
    spyApi();
    const { container } = render(<MemoryRouter><SearchOverlay/></MemoryRouter>);
    open();
    await waitFor(() => expect(dialog(container)).not.toBeNull());
    await typeInto("usuarios");
    await waitFor(() => expect(screen.getByText("Buscar usuarios")).toBeTruthy());

    fireEvent.click(screen.getByText("Buscar usuarios"));
    await waitFor(() => expect(screen.getByText("disponível no cliente local")).toBeTruthy());
    expect(nav).not.toHaveBeenCalled();
  });

  it("shows local hits as soon as the local sources finish loading, even if typed before", async () => {
    navOf().mockReturnValue(vi.fn());
    // The connection blob stays pending: the user types before loadStable() resolves.
    let releaseConns: (value: unknown) => void = () => {};
    vi.spyOn(api, "search").mockResolvedValue({ hits: [] });
    vi.spyOn(api, "snippets").mockResolvedValue({ snippets: [] });
    vi.spyOn(api, "getConnectionsBlob").mockReturnValue(
      new Promise((resolve) => { releaseConns = resolve; }) as never,
    );
    vi.spyOn(api, "httpClientCollection").mockResolvedValue({} as never);
    const { container } = render(<MemoryRouter><SearchOverlay/></MemoryRouter>);
    open();
    await waitFor(() => expect(dialog(container)).not.toBeNull());
    await typeInto("oracle");
    // Server has no hits and the local sources are still loading: empty state.
    await waitFor(() => expect(screen.getByText("nenhum resultado")).toBeTruthy());
    // The connections blob resolves late — the row must appear without retyping.
    releaseConns({ connections: [connection], revision: 1, upd: "" });
    await waitFor(() => expect(screen.getByText("Prod Oracle")).toBeTruthy());
  });

  it("shows the empty state when nothing matches", async () => {
    navOf().mockReturnValue(vi.fn());
    spyApi();
    const { container } = render(<MemoryRouter><SearchOverlay/></MemoryRouter>);
    open();
    await waitFor(() => expect(dialog(container)).not.toBeNull());
    await typeInto("zzqwx-not-match");
    await waitFor(() => expect(screen.getByText("nenhum resultado")).toBeTruthy());
  });

  it("moves the highlight with arrows and opens the highlighted row with Enter", async () => {
    const nav = vi.fn();
    navOf().mockReturnValue(nav);
    spyApi();
    const { container } = render(<MemoryRouter><SearchOverlay/></MemoryRouter>);
    open();
    await waitFor(() => expect(dialog(container)).not.toBeNull());
    // two server hits for this query, so the second row is a real target
    serverMatches["dois"] = [
      { kind: "note", id: 42, title: "Primeira", subtitle: "", route: "/notas/42" },
      { kind: "note", id: 43, title: "Segunda", subtitle: "", route: "/notas/43" },
    ];
    await typeInto("dois");
    await waitFor(() => expect(screen.getByText("Segunda")).toBeTruthy());

    fireEvent.keyDown(window, { key: "ArrowDown" });
    fireEvent.keyDown(window, { key: "Enter" });
    await waitFor(() => expect(nav).toHaveBeenCalledWith("/notas/43"));
  });

  it("closes with Escape", async () => {
    navOf().mockReturnValue(vi.fn());
    spyApi();
    const { container } = render(<MemoryRouter><SearchOverlay/></MemoryRouter>);
    open();
    await waitFor(() => expect(dialog(container)).not.toBeNull());
    fireEvent.keyDown(window, { key: "Escape" });
    await waitFor(() => expect(dialog(container)).toBeNull());
  });
});
