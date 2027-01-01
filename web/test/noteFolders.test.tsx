import { cleanup, fireEvent, render, screen } from "@testing-library/react";
import { afterEach } from "vitest";
import { MemoryRouter } from "react-router-dom";
import { expect, it, vi } from "vitest";
import { NoteNavigation } from "../src/pages/NoteNavigation";

const folders = [
  { id: 1, parent: null, name: "Pai", crea: "" },
  { id: 2, parent: 1, name: "Filha", crea: "" },
];

const notes = [
  { revision: 1, id: 10, title: "Nota na filha", body: "", crea: "", upd: "", folderId: 2, tagIds: [] },
  { revision: 1, id: 11, title: "Nota na raiz", body: "", crea: "", upd: "", folderId: null, tagIds: [] },
];

const baseProps = {
  notes,
  folders,
  tags: [],
  visible: notes,
  currentId: 0,
  q: "",
  setQ: () => {},
  here: null,
  setHere: () => {},
  tagHere: null,
  setTagHere: () => {},
  open: {},
  setOpen: () => {},
  dropOn: null,
  setDropOn: () => {},
  actions: {
    openNote: vi.fn(),
    create: vi.fn(),
    addFolder: vi.fn(),
    addTag: vi.fn(),
    renameFolder: vi.fn(),
    removeFolder: vi.fn(),
    renameTag: vi.fn(),
    removeTag: vi.fn(),
    dropOnTag: vi.fn(),
    dropItem: vi.fn(),
  },
};

afterEach(() => cleanup());

function renderNav(overrides: Partial<Parameters<typeof NoteNavigation>[0]> = {}) {
  return render(
    <MemoryRouter>
      <NoteNavigation {...baseProps} {...overrides} />
    </MemoryRouter>,
  );
}

it("keeps all folders closed when open state is empty", () => {
  renderNav();
  expect(screen.queryByText("Filha")).toBeNull();
  expect(screen.queryByText("Nota na filha")).toBeNull();
  expect(screen.getByText("Nota na raiz")).not.toBeNull();
});

it("opens a folder when its chevron is clicked", () => {
  const setOpen = vi.fn();
  renderNav({ setOpen });
  fireEvent.click(screen.getByTitle("abrir"));
  expect(setOpen).toHaveBeenCalledWith(expect.any(Function));
  const update = setOpen.mock.calls[0][0] as (o: Record<number, boolean>) => Record<number, boolean>;
  expect(update({})).toEqual({ 1: true });
});

it("renders nested folder content when explicitly open", () => {
  renderNav({ open: { 1: true, 2: true } });
  expect(screen.getByText("Filha")).not.toBeNull();
  expect(screen.getByText("Nota na filha")).not.toBeNull();
});
