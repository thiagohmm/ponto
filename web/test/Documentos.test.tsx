import { cleanup, fireEvent, render, screen } from "@testing-library/react";
import { MemoryRouter, Route, Routes, useNavigate } from "react-router-dom";
import { afterEach, expect, it, vi } from "vitest";
import { DocumentsPage } from "../src/pages/Documentos";
import { api } from "../src/api";
import type { DocFile, DocList, DocTag } from "../src/types";

vi.mock("../src/Company", () => ({
  useCompany: () => ({ active: { id: 1 }, reload: async () => {} }),
}));

const listMock = vi.fn();
const createTagMock = vi.fn();
const setTagsMock = vi.fn();
const bytesMock = vi.fn();

vi.mock("../src/api", () => ({
  api: {
    documents: (...args: unknown[]) => listMock(...args),
    createDocTag: (...args: unknown[]) => createTagMock(...args),
    setDocTags: (...args: unknown[]) => setTagsMock(...args),
    removeDocTag: vi.fn(),
    renameDocument: vi.fn(),
    removeDocument: vi.fn(),
    uploadDocument: vi.fn(),
    documentDownloadUrl: (id: number) => "/api/documents/" + id + "/download?companyId=1",
    documentBytes: (...args: unknown[]) => bytesMock(...args),
  },
}));

const tag = (over: Partial<DocTag> = {}): DocTag => ({
  id: 3, name: "Fiscal", color: "#ff9500", crea: "2026-12-01", ...over,
});

const doc = (over: Partial<DocFile> = {}): DocFile => ({
  state: "ready", id: 7, name: "relatorio.pdf", size: 1234,
  ctype: "application/pdf", crea: "2026-12-01 10:00", tags: [], ...over,
});

const payload = (documents: DocFile[], tags: DocTag[] = []): DocList => ({
  total: documents.length, documents, tags,
});

afterEach(() => {
  cleanup();
  vi.clearAllMocks();
});

function renderAt(route = "/documentos") {
  return render(
    <MemoryRouter initialEntries={[route]}>
      <Routes>
        <Route path="/documentos" element={<DocumentsPage />} />
      </Routes>
    </MemoryRouter>,
  );
}

it("lists documents with kind, size and tags", async () => {
  listMock.mockResolvedValue(payload([doc({ tags: [tag()] })]));
  renderAt();
  expect(await screen.findByRole("button", { name: /relatorio\.pdf/ })).toBeTruthy();
  expect(screen.getByText("Fiscal")).toBeTruthy();
  expect(screen.getByText("PDF")).toBeTruthy();
  expect(screen.getByText("1,2 KB")).toBeTruthy();
});

it("filters the list by the selected tag chip", async () => {
  const fiscal = tag();
  listMock.mockResolvedValue(payload([doc({ tags: [fiscal] })], [fiscal]));
  renderAt();
  await screen.findByRole("button", { name: /relatorio\.pdf/ });
  const chip = await screen.findByRole("tab", { name: "Fiscal" });
  listMock.mockResolvedValue(payload([doc({ tags: [fiscal] })], [fiscal]));
  fireEvent.click(chip);
  expect(await vi.waitFor(() => expect(listMock).toHaveBeenCalledWith({ q: undefined, tag: 3 }))).toBeTruthy();
});

it("creates a tag from the tag panel", async () => {
  createTagMock.mockResolvedValue(tag());
  listMock.mockResolvedValue(payload([]));
  renderAt();
  fireEvent.click(screen.getByRole("button", { name: "tags" }));
  const input = await screen.findByLabelText("nome da nova tag");
  fireEvent.change(input, { target: { value: "Contrato" } });
  fireEvent.click(screen.getByRole("button", { name: "criar" }));
  await vi.waitFor(() => expect(createTagMock).toHaveBeenCalledWith({ name: "Contrato", color: expect.any(String) }));
});

it("empty state explains how to send documents", async () => {
  listMock.mockResolvedValue(payload([]));
  renderAt();
  expect(await screen.findByText(/Arraste arquivos aqui/)).toBeTruthy();
});

it("global search deep link /documentos?doc=<id> opens the preview", async () => {
  listMock.mockResolvedValue(payload([doc({ id: 7, name: "relatorio.pdf" })]));
  bytesMock.mockResolvedValue(new Blob(["%PDF-1.4"], { type: "application/pdf" }));
  renderAt("/documentos?doc=7");
  expect(await screen.findByRole("dialog", { name: /relatorio\.pdf/ })).toBeTruthy();
  expect(bytesMock).toHaveBeenCalledWith(7);
});

function ReopenLink() {
  const nav = useNavigate();
  return <button onClick={() => nav("/documentos?doc=7")}>reabrir</button>;
}

it("reopens the same document from a repeated deep link", async () => {
  listMock.mockResolvedValue(payload([doc({ id: 7, name: "relatorio.pdf" })]));
  bytesMock.mockResolvedValue(new Blob(["%PDF-1.4"], { type: "application/pdf" }));
  render(
    <MemoryRouter initialEntries={["/documentos?doc=7"]}>
      <Routes>
        <Route path="/documentos" element={<><DocumentsPage /><ReopenLink /></>} />
      </Routes>
    </MemoryRouter>,
  );
  expect(await screen.findByRole("dialog", { name: /relatorio\.pdf/ })).toBeTruthy();
  // Closing the preview strips ?doc from the URL…
  fireEvent.keyDown(window, { key: "Escape" });
  expect(await vi.waitFor(() => expect(screen.queryByRole("dialog")).toBeNull())).toBeTruthy();
  // …and a new deep link to the same document opens it again.
  fireEvent.click(screen.getByText("reabrir"));
  expect(await screen.findByRole("dialog", { name: /relatorio\.pdf/ })).toBeTruthy();
});

it("deep link for a document that is not in the list opens nothing", async () => {
  listMock.mockResolvedValue(payload([]));
  renderAt("/documentos?doc=99");
  await screen.findByText(/Arraste arquivos aqui/);
  expect(screen.queryByRole("dialog")).toBeNull();
});