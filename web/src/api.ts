import type { Monitor, MonitorRun, MonitorSave, MonitorStats, AlertSettings, AlertsView, AssistJust, AssistNoteTags, AssistStatus, Bank, Company, CompanyList, Config, DayDigest, DayInfo, Diario, DocFile, DocList, DocTag, Entry, EntryList, Folder, GraphView, Home, KanbanBoard, KanbanCard, KanbanCardFile, KanbanColumn, Note, NoteBacklinks, NoteFile, NoteList, NoteLinks, NoteRevision, NoteSearchResult, NoteTemplate, SearchHit, Snippet, SqlClientConnections, Sum, SupportTicket, SupportTicketList, SupportTicketStatus, Tag, VaultMeta, VaultRecord } from "./types";
import { ApiError } from "./types";

export type EntrySave = { dia: string; tin: string; tout: string; just: string; closeOpen?: boolean; confirmMidnight?: boolean; confirmOverlap?: boolean };
export type ConfigSave = { who?: string; off?: string; daily?: string; vacuum?: boolean };
let companyId = 0;
export function selectApiCompany(id: number) { companyId = id; }
export function companyUrl(path: string) {
  if (!companyId) throw new Error("Selecione uma empresa antes de continuar.");
  return "/api" + path + (path.includes("?") ? "&" : "?") + "companyId=" + companyId;
}

async function parse(r: Response): Promise<unknown> {
  const text = await r.text();
  if (!text) return {};
  try { return JSON.parse(text); }
  catch { return { error: text }; }
}

function goLogin() {
  if (typeof location === "undefined") return;
  if (location.pathname === "/login") return;
  const next = location.pathname + location.search;
  location.assign("/login" + (next && next !== "/" ? "?next=" + encodeURIComponent(next) : ""));
}

function fail(r: Response, body: { error?: string; message?: string; need?: string; requestId?: string }) {
  if (r.status === 401) goLogin();
  throw new ApiError((body.error || body.message || r.statusText) + (r.status >= 500 && body.requestId ? " (" + body.requestId + ")" : ""), r.status, body.need);
}

async function req<T>(path: string, init?: RequestInit, catalog = false): Promise<T> {
  const r = await fetch(catalog ? "/api" + path : companyUrl(path), {
    ...init,
    credentials: "include",
    headers: { "Content-Type": "application/json", ...(init?.headers ?? {}) },
  });
  if (r.status === 204) return undefined as T;
  const body = await parse(r) as { error?: string; message?: string; need?: string; requestId?: string };
  if (!r.ok) fail(r, body);
  return body as T;
}

async function authReq<T>(path: string, init?: RequestInit): Promise<T> {
  const r = await fetch("/api" + path, {
    ...init,
    credentials: "include",
    headers: { "Content-Type": "application/json", ...(init?.headers ?? {}) },
  });
  const body = await parse(r) as { error?: string; message?: string; need?: string; requestId?: string };
  if (!r.ok) {
    // login/me should not bounce to /login on 401 — the gate handles it
    throw new ApiError(body.error || body.message || r.statusText, r.status, body.need);
  }
  return body as T;
}

export const api = {
  me: () => authReq<{ user: string; activeId?: number; companies?: Company[] }>("/me"),
  login: (user: string, password: string) =>
    authReq<{ ok: boolean; user: string }>("/login", { method: "POST", body: JSON.stringify({ user, password }) }),
  logout: () => authReq<{ ok: boolean }>("/logout", { method: "POST" }),
  retryStorage: () => req<{ ok: boolean }>("/storage/retry", { method: "POST" }),
  // ---- central de alertas -------------------------------------------------
  alerts: () => req<AlertsView>("/alerts"),
  saveAlertSettings: (body: AlertSettings) =>
    req<AlertSettings>("/alerts/settings", { method: "PUT", body: JSON.stringify(body) }),
  /** Grafo de conhecimento: kinds vazios = todos; limit 50..1000 (default 500). */
  graph: (kinds?: string[], limit?: number) => {
    const p = new URLSearchParams();
    if (kinds && kinds.length) p.set("kinds", kinds.join(","));
    if (limit) p.set("limit", String(limit));
    const qs = p.toString();
    return req<GraphView>("/graph" + (qs ? "?" + qs : ""));
  },
  home: () => req<Home>("/home"),
  entries: (q: { q?: string; dia?: string; n?: number; skip?: number }) => {
    const p = new URLSearchParams();
    if (q.q) p.set("q", q.q);
    if (q.dia) p.set("dia", q.dia);
    if (q.n) p.set("n", String(q.n));
    if (q.skip) p.set("skip", String(q.skip));
    const qs = p.toString();
    return req<EntryList>("/entries" + (qs ? "?" + qs : ""));
  },
  /** A date range (several months) instead of one day/month filter. */
  entriesRange: (from: string, to: string, n = 500, q = "") =>
    req<EntryList>("/entries?from=" + encodeURIComponent(from) + "&to=" + encodeURIComponent(to) + "&n=" + n + "&q=" + encodeURIComponent(q)),
  entry: (id: number) => req<Entry>("/entries/" + id),
  create: (body: EntrySave) =>
    req<Entry>("/entries", { method: "POST", body: JSON.stringify(body) }),
  update: (id: number, body: EntrySave) =>
    req<Entry>("/entries/" + id, { method: "PUT", body: JSON.stringify(body) }),
  remove: (id: number) => req<{ ok: boolean }>("/entries/" + id, { method: "DELETE" }),
  removeDay: (dia: string) => req<{ ok: boolean; deleted: number }>("/days/" + encodeURIComponent(dia), { method: "DELETE" }),
  setFalta: (dia: string, on: boolean) =>
    req<{ ok: boolean; dia: string; diaIso: string; falta: boolean; warn: string }>(
      "/days/" + encodeURIComponent(dia) + "/falta", { method: "PUT", body: JSON.stringify({ on }) }),
  setNormal: (dia: string, on: boolean) =>
    req<{ ok: boolean; dia: string; diaIso: string; normal: boolean; warn: string }>(
      "/days/" + encodeURIComponent(dia) + "/normal", { method: "PUT", body: JSON.stringify({ on }) }),
  bank: (ym?: string) => req<Bank>("/bank" + (ym ? "?ym=" + encodeURIComponent(ym) : "")),
  day: (dia: string) => req<DayInfo>("/day?dia=" + encodeURIComponent(dia)),
  holiday: (dia: string) => req<{ dia: string; off: string }>("/holiday?dia=" + encodeURIComponent(dia)),
  sum: (from: string, to: string) =>
    req<Sum>("/sum?from=" + encodeURIComponent(from) + "&to=" + encodeURIComponent(to)),
  config: () => req<Config>("/config"),
  saveConfig: (body: ConfigSave) =>
    req<Config>("/config", { method: "PUT", body: JSON.stringify(body) }),
  companies: () => req<CompanyList>("/companies", undefined, true),
  createCompany: (body: { name: string; off?: string; daily?: string }) =>
    req<Company>("/companies", { method: "POST", body: JSON.stringify(body) }),
  updateCompany: (id: number, body: { name?: string; off?: string; daily?: string }) =>
    req<Company>("/companies/" + id, { method: "PUT", body: JSON.stringify(body) }),
  removeCompany: (id: number) =>
    req<{ ok: boolean }>("/companies/" + id, { method: "DELETE" }),
  activateCompany: (id: number) =>
    req<Company & { activeId: number }>("/companies/active", { method: "PUT", body: JSON.stringify({ id }) }),
  exportUrl: (kind: string, from: string, to: string) =>
    companyUrl("/export/" + kind + "?from=" + encodeURIComponent(from) + "&to=" + encodeURIComponent(to)),
  notes: (q?: string) =>
    req<NoteList>("/notes" + (q ? "?q=" + encodeURIComponent(q) : "")),
  note: (id: number) => req<Note>("/notes/" + id),
  createNote: (body: { title: string; body: string; folderId?: number | null; tagIds?: number[] }) =>
    req<Note>("/notes", { method: "POST", body: JSON.stringify(body) }),
  updateNote: (id: number, body: { title: string; body: string; revision: number }) =>
    req<Note>("/notes/" + id, { method: "PUT", body: JSON.stringify(body) }),
  moveNote: (id: number, folderId: number | null) =>
    req<Note>("/notes/" + id + "/folder", { method: "PUT", body: JSON.stringify({ folderId }) }),
  tagNote: (id: number, body: { tagId?: number; tagIds?: number[] }) =>
    req<Note>("/notes/" + id + "/tags", { method: "PUT", body: JSON.stringify(body) }),
  searchNotes: (q: string, mode: string) =>
    req<NoteSearchResult>("/notes/search?q=" + encodeURIComponent(q) + "&mode=" + encodeURIComponent(mode)),
  noteRevisions: (id: number) =>
    req<{ revisions: NoteRevision[] }>("/notes/" + id + "/revisions"),
  noteRevision: (id: number, rid: number) =>
    req<NoteRevision>("/notes/" + id + "/revisions/" + rid),
  restoreNoteRevision: (id: number, revision: number) =>
    req<Note>("/notes/" + id + "/revisions/" + revision + "/restore", {
      method: "POST", body: JSON.stringify({ revision }),
    }),
  noteLinks: (id: number) =>
    req<NoteLinks>("/notes/" + id + "/links"),
  noteBacklinks: (id: number) =>
    req<NoteBacklinks>("/notes/" + id + "/backlinks"),
  noteTemplates: () =>
    req<{ templates: NoteTemplate[] }>("/note-templates"),
  createNoteTemplate: (name: string, body: string) =>
    req<NoteTemplate>("/note-templates", { method: "POST", body: JSON.stringify({ name, body }) }),
  updateNoteTemplate: (id: number, name: string, body: string) =>
    req<NoteTemplate>("/note-templates/" + id, { method: "PUT", body: JSON.stringify({ name, body }) }),
  removeNoteTemplate: (id: number) =>
    req<{ ok: boolean }>("/note-templates/" + id, { method: "DELETE" }),
  removeNote: (id: number) => req<{ ok: boolean }>("/notes/" + id, { method: "DELETE" }),
  files: (noteId: number) => req<{ files: NoteFile[] }>("/notes/" + noteId + "/files"),
  uploadFile: async (noteId: number, file: File) => {
    const fd = new FormData();
    fd.append("file", file);
    const r = await fetch(companyUrl("/notes/" + noteId + "/files"), { method: "POST", body: fd, credentials: "include" });
    const body = await parse(r) as { error?: string; message?: string; need?: string; requestId?: string };
    if (!r.ok) fail(r, body);
    return body as NoteFile;
  },
  removeFile: (noteId: number, fileId: number) =>
    req<{ ok: boolean }>("/notes/" + noteId + "/files/" + fileId, { method: "DELETE" }),
  fileDownloadUrl: (noteId: number, fileId: number) =>
    companyUrl("/notes/" + noteId + "/files/" + fileId + "/download"),
  fileBytes: async (noteId: number, fileId: number): Promise<Blob> => {
    const r = await fetch(companyUrl("/notes/" + noteId + "/files/" + fileId + "/download"), { credentials: "include" });
    if (!r.ok) {
      const body = await parse(r) as { error?: string; message?: string; requestId?: string };
      fail(r, body);
    }
    return r.blob();
  },
  createFolder: (body: { name: string; parent?: number | null }) =>
    req<Folder>("/folders", { method: "POST", body: JSON.stringify(body) }),
  updateFolder: (id: number, body: { name?: string; parent?: number | null }) =>
    req<Folder>("/folders/" + id, { method: "PUT", body: JSON.stringify(body) }),
  removeFolder: (id: number) => req<{ ok: boolean }>("/folders/" + id, { method: "DELETE" }),
  createTag: (body: { name: string; color?: string }) =>
    req<Tag>("/tags", { method: "POST", body: JSON.stringify(body) }),
  updateTag: (id: number, body: { name?: string; color?: string }) =>
    req<Tag>("/tags/" + id, { method: "PUT", body: JSON.stringify(body) }),
  removeTag: (id: number) => req<{ ok: boolean }>("/tags/" + id, { method: "DELETE" }),
  kanban: () => req<KanbanBoard>("/kanban"),
  kanbanActivity: (dia: string) =>
    req<{ dia: string; titles: string[] }>("/kanban/activity?dia=" + encodeURIComponent(dia)),
  createKanbanColumn: (body: { name: string }) =>
    req<KanbanColumn>("/kanban/columns", { method: "POST", body: JSON.stringify(body) }),
  updateKanbanColumn: (id: number, body: { name?: string; position?: number }) =>
    req<KanbanColumn>("/kanban/columns/" + id, { method: "PUT", body: JSON.stringify(body) }),
  removeKanbanColumn: (id: number) =>
    req<{ ok: boolean }>("/kanban/columns/" + id, { method: "DELETE" }),
  createKanbanCard: (body: { title: string; body?: string; columnId: number }) =>
    req<KanbanCard>("/kanban/cards", { method: "POST", body: JSON.stringify(body) }),
  updateKanbanCard: (id: number, body: { title: string; body: string; done: string; due: string; revision: number }) =>
    req<KanbanCard>("/kanban/cards/" + id, { method: "PUT", body: JSON.stringify(body) }),
  moveKanbanCard: (id: number, body: { columnId: number; position: number }) =>
    req<KanbanCard>("/kanban/cards/" + id + "/move", { method: "PUT", body: JSON.stringify(body) }),
  blockKanbanCard: (id: number, body: { kind: string; reason: string }) =>
    req<KanbanCard>("/kanban/cards/" + id + "/block", { method: "POST", body: JSON.stringify(body) }),
  unblockKanbanCard: (id: number) =>
    req<KanbanCard>("/kanban/cards/" + id + "/unblock", { method: "POST", body: "{}" }),
  removeKanbanCard: (id: number) =>
    req<{ ok: boolean }>("/kanban/cards/" + id, { method: "DELETE" }),
  kanbanFiles: (cardId: number) => req<{ files: KanbanCardFile[] }>("/kanban/cards/" + cardId + "/files"),
  uploadKanbanFile: async (cardId: number, file: File) => {
    const fd = new FormData();
    fd.append("file", file);
    const r = await fetch(companyUrl("/kanban/cards/" + cardId + "/files"), { method: "POST", body: fd, credentials: "include" });
    const body = await parse(r) as { error?: string; message?: string; need?: string; requestId?: string };
    if (!r.ok) fail(r, body);
    return body as KanbanCardFile;
  },
  removeKanbanFile: (cardId: number, fileId: number) =>
    req<{ ok: boolean }>("/kanban/cards/" + cardId + "/files/" + fileId, { method: "DELETE" }),
  kanbanFileDownloadUrl: (cardId: number, fileId: number) =>
    companyUrl("/kanban/cards/" + cardId + "/files/" + fileId + "/download"),
  kanbanFileBytes: async (cardId: number, fileId: number): Promise<Blob> => {
    const r = await fetch(companyUrl("/kanban/cards/" + cardId + "/files/" + fileId + "/download"), { credentials: "include" });
    if (!r.ok) {
      const body = await parse(r) as { error?: string; message?: string; requestId?: string };
      fail(r, body);
    }
    return r.blob();
  },
  justCategories: () =>
    authReq<{ categories: { code: string; label: string; synonyms: string[]; phrases: string[] }[] }>(
      "/just-categories"),
  assistStatus: () => req<AssistStatus>("/assist/status"),
  assistNoteTags: (body: { title: string; body: string; tags: { id: number; name: string }[] }) =>
    req<AssistNoteTags>("/assist/note-tags", { method: "POST", body: JSON.stringify(body) }),
  assistJust: (body: { text: string }) =>
    req<AssistJust>("/assist/just", { method: "POST", body: JSON.stringify(body) }),
  diario: (dia: string) => req<Diario>("/diario?dia=" + encodeURIComponent(dia)),
  gerarResumoDiario: (dia: string) =>
    req<DayDigest>("/diario/resumo", { method: "POST", body: JSON.stringify({ dia }) }),

  // ---- cofre --------------------------------------------------------------
  // Every one of these moves sealed text. The API never sees a password because there is
  // nothing here to see: `blob` and `check` are opaque strings to the server, and the master
  // password is not a parameter of any call — it becomes a key in this tab's memory first.
  vault: () => req<VaultMeta>("/vault"),
  sealVault: (body: { kdf: string; salt: string; iterations: number; check: string }) =>
    req<VaultMeta>("/vault", { method: "POST", body: JSON.stringify(body) }),
  vaultItems: (company?: number) =>
    req<{ items: VaultRecord[] }>("/vault/items" + (company ? "?company=" + company : "")),
  createVaultItem: (body: { companyId: number; blob: string }) =>
    req<VaultRecord>("/vault/items", { method: "POST", body: JSON.stringify(body) }),
  importVaultItems: (items: { companyId: number; blob: string }[]) =>
    req<{ imported: number; items: VaultRecord[] }>("/vault/items/bulk", { method: "POST", body: JSON.stringify({ items }) }),
  updateVaultItem: (id: number, body: { blob: string; revision: number }) =>
    req<VaultRecord>("/vault/items/" + id, { method: "PUT", body: JSON.stringify(body) }),
  removeVaultItem: (id: number) => req<{ ok: boolean }>("/vault/items/" + id, { method: "DELETE" }),
  /** Forgets the active company's credentials. Every other company keeps its rows. */
  wipeVaultCompany: () => req<{ ok: boolean; deleted: number; company: number }>("/vault/company", { method: "DELETE" }),
  /** A new master password: the whole vault comes back re-sealed, in one request. */
  vaultRekey: (body: { kdf: string; salt: string; iterations: number; check: string; items: { id: number; blob: string; revision: number }[] }) =>
    req<VaultMeta>("/vault/rekey", { method: "POST", body: JSON.stringify(body) }),

  monitors: () => req<{ monitors: Monitor[] }>("/monitors"),
  createMonitor: (body: MonitorSave) => req<Monitor>("/monitors", { method: "POST", body: JSON.stringify(body) }),
  updateMonitor: (id: number, body: MonitorSave) => req<Monitor>("/monitors/" + id, { method: "PUT", body: JSON.stringify(body) }),
  deleteMonitor: (id: number) => req<void>("/monitors/" + id, { method: "DELETE" }),
  pauseMonitor: (id: number) => req<Monitor>("/monitors/" + id + "/pause", { method: "POST" }),
  resumeMonitor: (id: number) => req<Monitor>("/monitors/" + id + "/resume", { method: "POST" }),
  runMonitor: (id: number) => req<{ ok: boolean }>("/monitors/" + id + "/run", { method: "POST" }),
  monitorHistory: (id: number, hours = 24, limit = 100) => req<{ history: MonitorRun[]; stats: MonitorStats }>("/monitors/" + id + "/history?hours=" + hours + "&limit=" + limit),

  // ---- ponto-http collection (shared curls / requests) ---------------------
  httpClientCollection: () => req<Record<string, unknown>>("/http-client/collection"),
  saveHttpClientCollection: (body: unknown) =>
    req<Record<string, unknown>>("/http-client/collection", { method: "PUT", body: JSON.stringify(body) }),

  // ---- unified global search (Ctrl/Cmd+K) ----------------------------------
  /** Hits across notes, support tickets and kanban cards (all domain data). */
  search: (q: string) =>
    req<{ hits: SearchHit[] }>("/search?q=" + encodeURIComponent(q)),
  /** Shared SQL templates (same list the SQL client exposes in `SNIPPETS`). */
  snippets: () => req<{ snippets: Snippet[] }>("/snippets"),
  /** SQL client connections for the active company (plain JSON on the wire). */
  getConnectionsBlob: () => req<SqlClientConnections>("/sql-client/connections"),

  // ---- chamados de suporte -------------------------------------------------
  tickets: (params?: { q?: string; status?: string; system?: string }) => {
    const sp = new URLSearchParams();
    if (params?.q) sp.set("q", params.q);
    if (params?.status) sp.set("status", params.status);
    if (params?.system) sp.set("system", params.system);
    const qs = sp.toString();
    return req<SupportTicketList>("/tickets" + (qs ? "?" + qs : ""));
  },
  createTicket: (body: {
    code?: string;
    title: string;
    url: string;
    status?: SupportTicketStatus;
    system?: string;
    openedAt?: string;
    notes?: string;
    noteId?: number | null;
    kanbanCardId?: number | null;
  }) => req<SupportTicket>("/tickets", { method: "POST", body: JSON.stringify(body) }),
  updateTicket: (
    id: number,
    body: {
      code?: string;
      title: string;
      url: string;
      status: SupportTicketStatus;
      system?: string;
      openedAt?: string;
      notes?: string;
      noteId?: number | null;
      kanbanCardId?: number | null;
      revision: number;
    },
  ) => req<SupportTicket>("/tickets/" + id, { method: "PUT", body: JSON.stringify(body) }),
  updateTicketStatus: (id: number, body: { status: SupportTicketStatus; revision: number }) =>
    req<SupportTicket>("/tickets/" + id + "/status", { method: "PATCH", body: JSON.stringify(body) }),
  removeTicket: (id: number) =>
    req<{ ok: boolean; id: number }>("/tickets/" + id, { method: "DELETE" }),

  // ---- documentos ----------------------------------------------------------------
  documents: (params?: { q?: string; tag?: number }) => {
    const sp = new URLSearchParams();
    if (params?.q) sp.set("q", params.q);
    if (params?.tag) sp.set("tag", String(params.tag));
    const qs = sp.toString();
    return req<DocList>("/documents" + (qs ? "?" + qs : ""));
  },
  uploadDocument: async (file: File) => {
    const fd = new FormData();
    fd.append("file", file);
    const r = await fetch(companyUrl("/documents"), { method: "POST", body: fd, credentials: "include" });
    const body = await parse(r) as { error?: string; message?: string; need?: string; requestId?: string };
    if (!r.ok) fail(r, body);
    return body as DocFile;
  },
  renameDocument: (id: number, name: string) =>
    req<DocFile>("/documents/" + id, { method: "PUT", body: JSON.stringify({ name }) }),
  removeDocument: (id: number) =>
    req<{ ok: boolean; id: number }>("/documents/" + id, { method: "DELETE" }),
  documentDownloadUrl: (id: number) =>
    companyUrl("/documents/" + id + "/download"),
  documentBytes: async (id: number): Promise<Blob> => {
    const r = await fetch(companyUrl("/documents/" + id + "/download"), { credentials: "include" });
    if (!r.ok) {
      const body = await parse(r) as { error?: string; message?: string; requestId?: string };
      fail(r, body);
    }
    return r.blob();
  },
  createDocTag: (body: { name: string; color?: string }) =>
    req<DocTag>("/document-tags", { method: "POST", body: JSON.stringify(body) }),
  updateDocTag: (id: number, body: { name?: string; color?: string }) =>
    req<DocTag>("/document-tags/" + id, { method: "PUT", body: JSON.stringify(body) }),
  removeDocTag: (id: number) =>
    req<{ ok: boolean }>("/document-tags/" + id, { method: "DELETE" }),
  setDocTags: (id: number, tagIds: number[]) =>
    req<DocFile>("/documents/" + id + "/tags", { method: "PUT", body: JSON.stringify({ tagIds }) }),
};
