import { cleanup, fireEvent, render, screen } from "@testing-library/react";
import { afterEach } from "vitest";
import { MemoryRouter } from "react-router-dom";
import { expect, it, vi } from "vitest";
import { NoteNavigation } from "../src/pages/NoteNavigation";

const baseProps = {
  notes: [],
  folders: [],
  tags: [],
  visible: [],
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

it("renders the text/hybrid/semantic search mode switch when provided", () => {
  renderNav({ searchMode: "text", setSearchMode: () => {} });
  expect(screen.getByText("texto")).not.toBeNull();
  expect(screen.getByText("híbrido")).not.toBeNull();
  expect(screen.getByText("semântico")).not.toBeNull();
});

it("marks the active search mode as pressed", () => {
  renderNav({ searchMode: "semantic", setSearchMode: () => {} });
  const semantic = screen.getByText("semântico");
  expect(semantic.getAttribute("aria-pressed")).toBe("true");
  const text = screen.getByText("texto");
  expect(text.getAttribute("aria-pressed")).toBe("false");
});

it("calls setSearchMode with the clicked mode", () => {
  const setSearchMode = vi.fn();
  renderNav({ searchMode: "text", setSearchMode });
  fireEvent.click(screen.getByText("híbrido"));
  expect(setSearchMode).toHaveBeenCalledWith("hybrid");
  fireEvent.click(screen.getByText("semântico"));
  expect(setSearchMode).toHaveBeenCalledWith("semantic");
});

it("does not render the mode switch without searchMode", () => {
  renderNav();
  expect(screen.queryByText("semântico")).toBeNull();
});
