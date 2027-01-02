import { cleanup, fireEvent, render, screen, waitFor, within } from "@testing-library/react";
import { MemoryRouter } from "react-router-dom";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { api } from "../src/api";
import { KanbanPage } from "../src/pages/Kanban";
import type { KanbanBoard, KanbanCard } from "../src/types";

const crea = "2026-12-01T10:00:00";

function card(overrides: Partial<KanbanCard> = {}): KanbanCard {
  return {
    id: 1, columnId: 1, title: "Tarefa um", body: "", done: "", due: "", project: "",
    position: 0, revision: 1, crea, upd: crea, blocked: false, blocks: [],
    ...overrides,
  };
}

function boardFixture(): KanbanBoard {
  return {
    columns: [
      { id: 1, name: "A fazer", position: 0, crea },
      { id: 2, name: "Em andamento", position: 1, crea },
      { id: 3, name: "Feito", position: 2, crea },
    ],
    cards: [
      card({ id: 1, title: "Card raptor um", project: "raptor", position: 0 }),
      card({ id: 2, title: "Card raptor dois", project: "raptor", columnId: 2, position: 0 }),
      card({ id: 3, title: "Card tradenxt", project: "tradenxt", columnId: 2, position: 1 }),
      card({ id: 4, title: "Card sem projeto", position: 1 }),
    ],
  };
}

function renderBoard() {
  return render(
    <MemoryRouter>
      <KanbanPage />
    </MemoryRouter>,
  );
}

async function openCard(title: string) {
  fireEvent.click(await screen.findByText(title));
  return screen.findByRole("dialog", { name: "Editar cartão" });
}

describe("Kanban projeto", () => {
  beforeEach(() => {
    vi.restoreAllMocks();
    vi.spyOn(api, "kanban").mockResolvedValue(boardFixture());
    vi.spyOn(api, "kanbanFiles").mockResolvedValue({ files: [] });
  });
  afterEach(() => {
    cleanup();
  });

  it("shows the project badge on each card", async () => {
    renderBoard();
    await screen.findByText("Card raptor um");

    const first = screen.getByText("Card raptor um").closest("article");
    expect(first?.querySelector(".kanban-project")?.textContent).toBe("raptor");

    const tradenxt = screen.getByText("Card tradenxt").closest("article");
    expect(tradenxt?.querySelector(".kanban-project")?.textContent).toBe("tradenxt");

    const sem = screen.getByText("Card sem projeto").closest("article");
    expect(sem?.querySelector(".kanban-project")).toBeNull();
  });

  it("filters cards by project chips", async () => {
    renderBoard();
    await screen.findByText("Card raptor um");

    // chips: todos, raptor, tradenxt, sem projeto
    expect(screen.getByRole("tab", { name: "todos" })).toBeTruthy();
    expect(screen.getByRole("tab", { name: "raptor" })).toBeTruthy();
    expect(screen.getByRole("tab", { name: "tradenxt" })).toBeTruthy();
    expect(screen.getByRole("tab", { name: "sem projeto" })).toBeTruthy();

    fireEvent.click(screen.getByRole("tab", { name: "tradenxt" }));

    await waitFor(() => {
      expect(screen.queryByText("Card raptor um")).toBeNull();
      expect(screen.queryByText("Card raptor dois")).toBeNull();
      expect(screen.queryByText("Card sem projeto")).toBeNull();
    });
    expect(screen.getByText("Card tradenxt")).toBeTruthy();

    // back to all
    fireEvent.click(screen.getByRole("tab", { name: "todos" }));
    await waitFor(() => {
      expect(screen.getByText("Card raptor um")).toBeTruthy();
      expect(screen.getByText("Card sem projeto")).toBeTruthy();
    });
  });

  it("groups the board in sections per project", async () => {
    renderBoard();
    await screen.findByText("Card raptor um");

    fireEvent.click(screen.getByRole("tab", { name: "Por projeto" }));

    const raptor = await screen.findByRole("region", { name: "raptor" });
    const tradenxt = screen.getByRole("region", { name: "tradenxt" });
    const sem = screen.getByRole("region", { name: "sem projeto" });

    expect(within(raptor).getByText("Card raptor um")).toBeTruthy();
    expect(within(raptor).getByText("Card raptor dois")).toBeTruthy();
    expect(within(raptor).queryByText("Card tradenxt")).toBeNull();
    expect(within(tradenxt).getByText("Card tradenxt")).toBeTruthy();
    expect(within(sem).getByText("Card sem projeto")).toBeTruthy();

    // every section shows the board columns
    expect(within(raptor).getByText("A fazer")).toBeTruthy();
    expect(within(raptor).getByText("Feito")).toBeTruthy();
  });

  it("saves the project from the card dialog", async () => {
    const updateSpy = vi.spyOn(api, "updateKanbanCard")
      .mockResolvedValue(card({ id: 4, title: "Card sem projeto", project: "raptor", revision: 2 }));

    renderBoard();
    await openCard("Card sem projeto");

    const input = screen.getByLabelText("Projeto") as HTMLInputElement;
    expect(input.value).toBe("");
    fireEvent.change(input, { target: { value: "raptor" } });
    fireEvent.click(screen.getByRole("button", { name: "Salvar" }));

    await waitFor(() => {
      expect(updateSpy).toHaveBeenCalledWith(4, expect.objectContaining({
        title: "Card sem projeto",
        project: "raptor",
        revision: 1,
      }));
    });
  });

  it("hides the sem projeto chip and resets the filter when no card is unprojected", async () => {
    vi.spyOn(api, "kanban").mockResolvedValue({
      columns: boardFixture().columns,
      cards: [card({ id: 4, title: "Card sem projeto", position: 0 })],
    });
    vi.spyOn(api, "updateKanbanCard")
      .mockResolvedValue(card({ id: 4, title: "Card sem projeto", project: "raptor", revision: 2 }));

    renderBoard();
    await screen.findByText("Card sem projeto");

    fireEvent.click(screen.getByRole("tab", { name: "sem projeto" }));
    expect(screen.getByText("Card sem projeto")).toBeTruthy();

    await openCard("Card sem projeto");
    fireEvent.change(screen.getByLabelText("Projeto"), { target: { value: "raptor" } });
    fireEvent.click(screen.getByRole("button", { name: "Salvar" }));

    // the card got a project: the "sem projeto" chip disappears and the
    // stale filter falls back to "todos"
    await waitFor(() => {
      expect(screen.queryByRole("tab", { name: "sem projeto" })).toBeNull();
    });
    expect(screen.getByRole("tab", { name: "todos" })).toBeTruthy();
    await waitFor(() => {
      expect(screen.getByText("Card sem projeto")).toBeTruthy();
    });
  });
});