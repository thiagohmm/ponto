export type Entry = {
  id: number;
  dia: string;
  diaIso: string;
  d3: string;
  off: string;
  tin: string;
  tout: string;
  just: string;
  crea: string;
  dur: string;
  hours: string;
  open: boolean;
  closed: boolean;
  note: boolean;
};

export type EntryList = {
  total: number;
  shown: number;
  skip: number;
  mins: number;
  dur: string;
  hours: string;
  open: number;
  overtime: number;
  faltas: string[];
  normais: string[];
  entries: Entry[];
};

export type Company = {
  id: number;
  name: string;
  off: string;
  daily: string;
  bankPeriod: string;
  tolerance: string;
  crea: string;
};

export type CompanyList = {
  activeId: number;
  companies: Company[];
};

export type Home = {
  who: string;
  company: string;
  companyId: number;
  records: number;
  monthMins: number;
  monthLabel: string;
  monthHours: string;
  saldo: string;
  saldoMins: number;
  planLabel: string;
  bankNeg: boolean;
  open: number;
  openSince: string;
  db: string;
  min: string;
  max: string;
  from: string;
  to: string;
  bankPeriod: string;
  bankPeriodLabel: string;
  bankBlockLabel: string;
  bankFrom: string;
  bankTo: string;
};

export type DayInfo = {
  dia: string;
  diaIso: string;
  d3: string;
  holiday: string;
  falta: boolean;
  normal: boolean;
  lastOut: string;
  open: Entry[];
  entries: Entry[];
};

export type DaySum = {
  dia: string;
  diaIso: string;
  d3: string;
  lines: number;
  mins: number;
  dur: string;
  hours: string;
};

export type Sum = {
  from: string;
  to: string;
  who: string;
  company?: string;
  total: string;
  hours: string;
  lines: number;
  open: number;
  saldo: string;
  saldoMins: number;
  faltas: number;
  plano: string;
  days: DaySum[];
};

export type BankDay = {
  dia: string;
  diaIso: string;
  d3: string;
  mins: number;
  dur: string;
  hours: string;
  falta: boolean;
  normal: boolean;
  kind: string;
};

/** Como o banco de horas da empresa acumula (mesma tabela do backend). */
export type BankPeriodId = "continuous" | "monthly" | "bimonthly" | "quarterly" | "semiannual" | "annual";

export const BANK_PERIODS: readonly { id: BankPeriodId; label: string; help: string }[] = [
  { id: "continuous", label: "Contínuo", help: "Um saldo único desde o primeiro registro — nunca zera." },
  { id: "monthly", label: "Mensal", help: "O saldo zera no começo de cada mês." },
  { id: "bimonthly", label: "Bimestral", help: "Blocos jan–fev, mar–abr… — o saldo zera a cada bloco." },
  { id: "quarterly", label: "Trimestral", help: "Blocos jan–mar, abr–jun… — o saldo zera a cada bloco." },
  { id: "semiannual", label: "Semestral", help: "Blocos jan–jun e jul–dez — o saldo zera a cada semestre." },
  { id: "annual", label: "Anual", help: "O saldo zera a cada ano civil." },
] as const;

/** Saldo de um período de acúmulo do banco (um bloco do calendário, ou tudo). */
export type PeriodSaldo = {
  key: string;
  label: string;
  from: string;
  to: string;
  fromYm: string;
  toYm: string;
  saldo: string;
  saldoMins: number;
};

export type Bank = {
  ym: string;
  saldo: string;
  saldoMins: number;
  dailyMins: number;
  toleranceMins: number;
  remaining: number;
  planMins: number;
  planLabel: string;
  neg: boolean;
  period: BankPeriodId;
  periodLabel: string;
  blockLabel: string;
  from: string;
  to: string;
  days: BankDay[];
  periods: PeriodSaldo[];
};

export type Config = {
  who: string;
  company: string;
  companyId: number;
  off: string;
  daily: string;
  dailyMins: number;
  db: string;
  records: number;
  from: string;
  to: string;
  java: string;
  postgres: string;
  nextOff: string[];
  storage: boolean;
  pendingObjects: number;
  uploadMib: number;
};

export type NoteFile = {
  state: "ready" | "uploading" | "failed";
  id: number;
  noteId: number;
  name: string;
  size: number;
  ctype: string;
  crea: string;
};

export type KanbanCardFile = {
  state: "ready" | "uploading" | "failed";
  id: number;
  cardId: number;
  name: string;
  size: number;
  ctype: string;
  crea: string;
};

export type AttachFile = {
  state: "ready" | "uploading" | "failed";
  id: number;
  name: string;
  size: number;
  ctype: string;
  crea: string;
};

export type Note = {
  revision: number;
  id: number;
  title: string;
  body: string;
  crea: string;
  upd: string;
  folderId: number | null;
  tagIds: number[];
  fileNames?: string[];
};

export type Folder = {
  id: number;
  parent: number | null;
  name: string;
  crea: string;
};

export type Tag = {
  id: number;
  name: string;
  color: string;
  crea: string;
};

export type DocTag = {
  id: number;
  name: string;
  color: string;
  crea: string;
};

export type DocFile = {
  state: "ready" | "uploading" | "failed";
  id: number;
  name: string;
  size: number;
  ctype: string;
  crea: string;
  tags: DocTag[];
};

export type DocList = {
  total: number;
  documents: DocFile[];
  tags: DocTag[];
};

export type NoteList = {
  total: number;
  notes: Note[];
  folders: Folder[];
  tags: Tag[];
};

export type KanbanColumn = {
  id: number;
  name: string;
  position: number;
  crea: string;
};

export type KanbanBlock = {
  id: number;
  cardId: number;
  kind: string;
  kindLabel: string;
  reason: string;
  crea: string;
  cleared: string;
};

export type KanbanCard = {
  id: number;
  columnId: number;
  title: string;
  body: string;
  done: string;
  due: string;
  project: string;
  position: number;
  revision: number;
  crea: string;
  upd: string;
  blocked: boolean;
  blocks: KanbanBlock[];
};

export const KANBAN_BLOCK_KINDS = [
  { id: "dependencia", label: "Dependência" },
  { id: "cliente", label: "Aguardando cliente" },
  { id: "tecnico", label: "Impedimento técnico" },
  { id: "informacao", label: "Falta de informação" },
  { id: "outro", label: "Outro" },
  { id: "chamado", label: "Chamado" },
] as const;

export type KanbanBoard = {
  columns: KanbanColumn[];
  cards: KanbanCard[];
};

export type AssistCategory = {
  code: string;
  label: string;
  synonyms: string[];
  phrases: string[];
};

export type AssistStatus = {
  available: boolean;
  model: string;
  categories: AssistCategory[];
};

export type AssistNoteTags = { tagIds: number[] };
export type AssistJust = { category: string; phrases: string[] };

export type DayDigest = {
  diaIso: string;
  summary: string;
  facts: string;
  model: string;
  crea: string;
  upd: string;
};

export type DiarioTimelineItem = {
  kind: string;
  at: string;
  id: number;
  title: string;
  detail: string;
};

export type DiarioCharts = {
  pairs: { label: string; mins: number; index: number }[];
  counts: { ponto: number; notas: number; kanban: number };
  dayMins: number;
  dailyMins: number;
};

export type Diario = {
  dia: string;
  diaIso: string;
  d3: string;
  holiday: string;
  falta: boolean;
  normal: boolean;
  entries: Entry[];
  notes: { id: number; title: string; excerpt: string; crea: string; upd: string }[];
  kanbanCards: { id: number; title: string; excerpt: string; column: string; done: string; crea: string; upd: string }[];
  kanbanBlocks: { id: number; cardId: number; cardTitle: string; kind: string; kindLabel: string; reason: string; crea: string; cleared: string }[];
  timeline: DiarioTimelineItem[];
  charts: DiarioCharts;
  digest: DayDigest | null;
};

/**
 * The cofre. Both types are opaque by design: `blob` is sealed text the app never parses,
 * and `check` is the verifier the browser opens locally to know a master password is right.
 * Nothing here carries a plaintext field — there is no `pass` on the wire, because the
 * server has no idea what a password is.
 */
export type VaultMeta = {
  sealed: boolean;
  kdf: string;
  salt: string;
  iterations: number;
  check: string;
  items: number;
  updatedAt: string;
};

export type VaultRecord = {
  id: number;
  companyId: number;
  blob: string;
  revision: number;
  createdAt: string;
  updatedAt: string;
};

export type NoteRevision = {
  id: number;
  noteId: number;
  title: string;
  body: string;
  created: string;
};

export type NoteRevisionList = {
  revisions: NoteRevision[];
};

export type NoteTemplate = {
  id: number;
  name: string;
  body: string;
  created: string;
};

export type NoteTemplateList = {
  templates: NoteTemplate[];
};

export type NoteLink = {
  id: number;
  title: string;
  kind: string;
};

export type NoteLinks = {
  links: NoteLink[];
};

export type NoteBacklinks = {
  backlinks: NoteLink[];
};

export type NoteSearchResult = {
  total: number;
  notes: Note[];
  mode: string;
};

/** One unified global-search result. `route` is a client path to navigate to. */
export type SearchHitKind = "note" | "ticket" | "card" | "document" | "entry" | "http" | "connection" | "snippet";
export type SearchHit = {
  kind: SearchHitKind;
  id: number | string;
  title: string;
  subtitle: string;
  route: string;
};

/** A shared SQL template (same list the SQL client exposes in `SNIPPETS`). */
export type Snippet = {
  label: string;
  sql: string;
};

/** A SQL client connection as stored by the local ponto-sql client (plaintext on the wire). */
export type SqlClientConnection = {
  id: string;
  name: string;
  type: string;
  host: string;
  port: number;
  database: string;
  user: string;
  environment?: string;
  jdbcUrl?: string;
};

/** Response of `GET /api/sql-client/connections`: connections plus server revision/timestamp. */
export type SqlClientConnections = {
  connections: SqlClientConnection[];
  revision: number;
  upd: string;
};

export type SupportTicketStatus =
  | "aberto"
  | "em_andamento"
  | "aguardando"
  | "resolvido"
  | "fechado"
  | "arquivado";

export const SUPPORT_TICKET_STATUSES: readonly { id: SupportTicketStatus; label: string }[] = [
  { id: "aberto", label: "Aberto" },
  { id: "em_andamento", label: "Em andamento" },
  { id: "aguardando", label: "Aguardando" },
  { id: "resolvido", label: "Resolvido" },
  { id: "fechado", label: "Fechado" },
  { id: "arquivado", label: "Arquivado" },
] as const;

/** Status editáveis no formulário — arquivar/restaurar é feito pelos botões da lista. */
export const SUPPORT_TICKET_FORM_STATUSES: readonly { id: SupportTicketStatus; label: string }[] =
  SUPPORT_TICKET_STATUSES.filter((st) => st.id !== "arquivado");

export type SupportTicket = {
  id: number;
  code: string;
  title: string;
  url: string;
  status: SupportTicketStatus;
  statusLabel: string;
  system: string;
  openedAt: string;
  openedAtBr: string;
  notes: string;
  noteId: number | null;
  noteTitle: string;
  kanbanCardId: number | null;
  kanbanCardTitle: string;
  revision: number;
  crea: string;
  upd: string;
};

export type SupportTicketList = {
  tickets: SupportTicket[];
  systems: string[];
  counts: Record<string, number>;
};

// ---- central de alertas -------------------------------------------------

export type AlertSeverity = "alta" | "media" | "baixa";
export type AlertKind = "ticket-old" | "card-overdue" | "card-stuck" | "block-open"
  | "balance-negative" | "sync-failed" | "doc-pending";
export type Alert = { key: string; kind: AlertKind; severity: AlertSeverity;
  title: string; detail: string; route: string; when: string };
export type AlertSettings = { ticketDays: number; cardStuckDays: number; blockDays: number };
export type AlertsView = { alerts: Alert[]; settings: AlertSettings };

/** Rótulos dos tipos de alerta, na ordem da central (mesma tabela do backend). */
export const ALERT_KIND_LABELS: readonly { id: AlertKind; label: string }[] = [
  { id: "ticket-old", label: "Chamado antigo" },
  { id: "card-overdue", label: "Tarefa vencida" },
  { id: "card-stuck", label: "Tarefa parada" },
  { id: "block-open", label: "Bloqueio aberto" },
  { id: "balance-negative", label: "Saldo negativo" },
  { id: "sync-failed", label: "Falha de sincronização" },
  { id: "doc-pending", label: "Documento pendente" },
] as const;

// Grafo de conhecimento: nós e arestas montados no backend a partir de notas,
// cartões, chamados, documentos, arquivos e tags. Espelha GraphRoutes.view().
export type GraphNodeKind = "note" | "card" | "ticket" | "doc" | "note-file" | "card-file" | "tag" | "doc-tag";
export interface GraphNode { key: string; kind: GraphNodeKind; id: number; label: string; }
export interface GraphEdge { source: string; target: string; kind: string; }
export interface GraphView { nodes: GraphNode[]; edges: GraphEdge[]; truncated: boolean; }

// Ordem dos kinds na toolbar e no init determinístico da simulação.
export const GRAPH_KIND_LABELS: { id: GraphNodeKind; label: string }[] = [
  { id: "note", label: "Notas" },
  { id: "card", label: "Cartões" },
  { id: "ticket", label: "Chamados" },
  { id: "doc", label: "Documentos" },
  { id: "note-file", label: "Arquivos de notas" },
  { id: "card-file", label: "Arquivos de cartões" },
  { id: "tag", label: "Tags" },
  { id: "doc-tag", label: "Tags de documentos" },
];

export class ApiError extends Error {
  status: number;
  need?: string;
  constructor(message: string, status: number, need?: string) {
    super(message);
    this.status = status;
    this.need = need;
  }
}
