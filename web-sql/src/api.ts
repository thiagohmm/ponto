// All HTTP to the local ponto-sql server lives here.

const token = (window as any).__PONTO_TOKEN__ ?? "";

export interface Connection {
  id: string;
  name: string;
  type: "POSTGRESQL" | "MYSQL" | "ORACLE" | "SQLSERVER" | string;
  connectionMode?: "HOST" | "URL";
  jdbcUrl?: string;
  host: string;
  port: number;
  database: string;
  user: string;
  authModel?: string;
  environment?: "DEV" | "HOMOLOG" | "PROD" | "";
  readOnly?: boolean;
  autoCommit?: boolean;
  connectTimeout?: number;
  queryTimeout?: number;
  // Oracle
  oracleConnectBy?: "SERVICE" | "SID" | "TNS" | "CUSTOM";
  oracleRole?: string;
  tnsAdmin?: string;
  oracleSslServerDnMatch?: boolean;
  oracleSslServerCertDn?: string;
  // PostgreSQL
  currentSchema?: string;
  applicationName?: string;
  sslFactory?: string;
  // MySQL
  allowPublicKeyRetrieval?: boolean;
  serverTimezone?: string;
  zeroDateTimeBehavior?: string;
  enabledTlsProtocols?: string;
  // SQL Server
  instanceName?: string;
  domain?: string;
  serverSpn?: string;
  encrypt?: "" | "false" | "true" | "strict";
  hostNameInCertificate?: string;
  multiSubnetFailover?: boolean;
  applicationIntent?: "" | "ReadWrite" | "ReadOnly";
  // SSL / TLS
  ssl?: boolean;
  sslMode?: string;
  sslProtocol?: string;
  sslCaCert?: string;
  sslClientCert?: string;
  sslClientKey?: string;
  sslTrustServer?: boolean;
  sslWallet?: string;
  sslTrustStore?: string;
  sslKeyStore?: string;
  // SSH Tunnel
  sshEnabled?: boolean;
  sshHost?: string;
  sshPort?: number;
  sshUser?: string;
  sshAuthType?: "PASSWORD" | "PUBLIC_KEY" | "AGENT";
  sshPrivateKeyPath?: string;
  sshLocalPort?: number;
  sshAliveIntervalMs?: number;
  sshConnectTimeoutMs?: number;
  // Driver properties
  driverProperties?: Record<string, string>;
}

export type ConnectionDraft = Partial<Connection> & {
  password?: string;
  sslKeyPassword?: string;
  sslTrustPassword?: string;
  sshPassword?: string;
  sshPrivateKey?: string;
  sshPassphrase?: string;
};

export interface TestConnectionResult {
  ok: boolean;
  product?: string;
  version?: string;
  elapsedMs?: number;
  error?: string;
}

export interface QueryResult {
  type: "select" | "update";
  sql: string;
  columns?: string[];
  labels?: string[];
  types?: number[];
  typeNames?: string[];
  rows?: Record<string, unknown>[];
  rowCount?: number;
  truncated?: boolean;
  updateCount?: number;
  extra?: QueryResult;
}

export interface ExecuteResponse {
  elapsedMs: number;
  results: QueryResult[];
}

export interface ExplainResponse {
  elapsedMs: number;
  sql: string;
  columns?: string[];
  labels?: string[];
  rows?: Record<string, unknown>[];
  rowCount?: number;
}

export interface OrderSpec {
  column: string;
  direction: "ASC" | "DESC";
}

export interface AggregateSpec {
  func: "COUNT" | "SUM" | "AVG" | "MIN" | "MAX";
  column: string;
}

export interface ColumnMeta {
  name: string;
  type: string;
  sqlType: number;
  size?: number;
  scale?: number;
  nullable: boolean;
  default?: string | null;
  position: number;
  autoIncrement?: boolean;
  remarks?: string;
  primaryKey?: boolean;
  foreignKey?: boolean;
}

export interface ForeignKeyInfo {
  name: string;
  fkSchema: string;
  fkTable: string;
  fkColumn: string;
  pkSchema: string;
  pkTable: string;
  pkColumn: string;
}

export interface IndexInfo {
  name: string;
  unique: boolean;
  columns: string[];
}

export interface TableDetails {
  schema: string;
  table: string;
  columns: ColumnMeta[];
  primaryKeys: string[];
  importedKeys: ForeignKeyInfo[];
  exportedKeys: ForeignKeyInfo[];
  indexes: IndexInfo[];
  ddl: string;
}

export interface TableDataResponse {
  rows: Record<string, unknown>[];
  columns: string[];
  columnMeta?: ColumnMeta[];
  primaryKeys?: string[];
  rowCount: number;
  hasMore?: boolean;
  truncated: boolean;
  executedSql?: string;
}

export interface GroupDataResponse {
  columns: string[];
  rows: Record<string, unknown>[];
  rowCount: number;
  executedSql: string;
}

export interface BatchEditRequest {
  connectionId: string;
  schema: string;
  table: string;
  inserts: Record<string, unknown>[];
  updates: { where: Record<string, unknown>; set: Record<string, unknown> }[];
  deletes: { where: Record<string, unknown> }[];
  dryRun?: boolean;
}

export interface BatchEditResponse {
  dryRun: boolean;
  sql: string[];
  inserted: number;
  updated: number;
  deleted: number;
}

export type ExportFormat = "csv" | "tsv" | "json" | "sql" | "markdown" | "html" | "xml";

export interface ExportOptions {
  format: ExportFormat;
  labels: string[];
  rows: Record<string, unknown>[];
  delimiter?: string;
  includeHeader?: boolean;
  dbType?: string;
  schema?: string;
  table?: string;
}

async function api<T>(method: string, path: string, body?: unknown): Promise<T> {
  const res = await fetch(path, {
    method,
    headers: {
      "Content-Type": "application/json",
      "X-Ponto-Token": token,
    },
    body: body === undefined ? undefined : JSON.stringify(body),
  });
  const text = await res.text();
  let data: any;
  try { data = text ? JSON.parse(text) : {}; } catch { data = { raw: text }; }
  if (!res.ok) {
    throw new Error(data?.error ?? `HTTP ${res.status}`);
  }
  return data as T;
}

export const apiListConnections = () =>
  api<{ connections: Connection[]; revision: number }>("GET", "/api/connections");

export const apiCreateConnection = (c: ConnectionDraft) =>
  api<Connection>("POST", "/api/connections", c);

export const apiUpdateConnection = (id: string, c: ConnectionDraft) =>
  api<Connection>("PUT", `/api/connections/${id}`, { ...c, id });

export const apiDeleteConnection = (id: string) =>
  api<{ deleted: boolean }>("DELETE", `/api/connections/${id}`);

export const apiTestConnection = (id: string) =>
  api<TestConnectionResult>("POST", `/api/connections/${id}/test`);

export const apiTestDraftConnection = (c: ConnectionDraft) =>
  api<TestConnectionResult>("POST", "/api/connections/test-draft", c);

export const apiExecute = (connectionId: string, sql: string, maxRows = 500) =>
  api<ExecuteResponse>("POST", "/api/execute", { connectionId, sql, maxRows });

export const apiExplain = (connectionId: string, sql: string) =>
  api<ExplainResponse>("POST", "/api/explain", { connectionId, sql });

export interface SchemaNode { kind: string; name: string; schema?: string; type?: string; columns?: any[]; children?: SchemaNode[]; }
export const apiSchemas = (connectionId: string) =>
  api<{ schemas: SchemaNode[] }>("GET", `/api/schema/${connectionId}/schemas`);

export const apiTables = (connectionId: string, schema: string) =>
  api<{ tables: SchemaNode[] }>("GET", `/api/schema/${connectionId}/${encodeURIComponent(schema)}/tables`);

export const apiColumns = (connectionId: string, schema: string, table: string) =>
  api<{ columns: ColumnMeta[] }>("GET",
    `/api/schema/${connectionId}/${encodeURIComponent(schema)}/${encodeURIComponent(table)}/columns`);

export const apiPrimaryKeys = (connectionId: string, schema: string, table: string) =>
  api<{ primaryKeys: string[] }>("GET",
    `/api/schema/${connectionId}/${encodeURIComponent(schema)}/${encodeURIComponent(table)}/primary-keys`);

export const apiTableDetails = (connectionId: string, schema: string, table: string) =>
  api<TableDetails>("GET",
    `/api/schema/${connectionId}/${encodeURIComponent(schema)}/${encodeURIComponent(table)}/details`);

// —— Editor autocomplete ——

export interface CompletionItem {
  name: string;
  schema?: string;
  type?: string;
  kind?: string;
}

export interface CompletionResponse {
  tables: CompletionItem[];
  columns: CompletionItem[];
  prefix?: string;
}

export const apiCompletion = (params: {
  connectionId: string;
  prefix: string;
  schema?: string | null;
  table?: string | null;
  limit?: number;
}) =>
  api<CompletionResponse>("POST", "/api/completion", { ...params, limit: params.limit ?? 60 });

export const apiCompletionInvalidate = (connectionId: string) =>
  api<{ ok: boolean }>("POST", "/api/completion/invalidate", { connectionId });

export const apiTableData = (params: {
  connectionId: string;
  schema: string;
  table: string;
  limit?: number;
  offset?: number;
  where?: string;
  orderBy?: OrderSpec[];
  columns?: string[];
}) =>
  api<TableDataResponse>("POST", "/api/table-data", params);

export const apiTableCount = (connectionId: string, schema: string, table: string, where?: string) =>
  api<{ count: number }>("POST", "/api/table-data/count", { connectionId, schema, table, where });

export const apiTableGroup = (params: {
  connectionId: string;
  schema: string;
  table: string;
  where?: string;
  groupBy: string[];
  aggregates: AggregateSpec[];
  limit?: number;
}) =>
  api<GroupDataResponse>("POST", "/api/table-data/group", params);

export const apiBatchEdit = (req: BatchEditRequest) =>
  api<BatchEditResponse>("POST", "/api/edit/batch", req);

export const apiUpdateRow = (connectionId: string, schema: string, table: string,
                              where: Record<string, unknown>, set: Record<string, unknown>) =>
  api<{ updated: number }>("POST", "/api/edit/update", { connectionId, schema, table, where, set });

export const apiInsertRow = (connectionId: string, schema: string, table: string,
                              row: Record<string, unknown>) =>
  api<{ inserted: number }>("POST", "/api/edit/insert", { connectionId, schema, table, row });

export const apiDeleteRow = (connectionId: string, schema: string, table: string,
                              where: Record<string, unknown>) =>
  api<{ deleted: number }>("POST", "/api/edit/delete", { connectionId, schema, table, where });

const EXT_BY_FORMAT: Record<ExportFormat, string> = {
  csv: "csv",
  tsv: "tsv",
  json: "json",
  sql: "sql",
  markdown: "md",
  html: "html",
  xml: "xml",
};

export async function apiExportText(opts: ExportOptions): Promise<string> {
  const res = await fetch("/api/export", {
    method: "POST",
    headers: { "Content-Type": "application/json", "X-Ponto-Token": token },
    body: JSON.stringify(opts),
  });
  if (!res.ok) throw new Error(await res.text());
  return res.text();
}

export async function apiExportDownload(opts: ExportOptions): Promise<void> {
  const text = await apiExportText(opts);
  const blob = new Blob([text], { type: "text/plain;charset=utf-8" });
  const url = URL.createObjectURL(blob);
  const a = document.createElement("a");
  a.href = url;
  const base = (opts.table || "resultado").replace(/[^A-Za-z0-9_.-]/g, "_");
  a.download = `${base}.${EXT_BY_FORMAT[opts.format]}`;
  document.body.appendChild(a);
  a.click();
  a.remove();
  setTimeout(() => URL.revokeObjectURL(url), 5000);
}

// —— Sync (igual ponto-http) ——

export interface RemoteSyncConfig {
  url: string;
  user: string;
  hasPassword: boolean;
  companyId: number;
  enabled: boolean;
  configured: boolean;
  configPath?: string;
}

export const apiRemoteConfig = () =>
  api<RemoteSyncConfig>("GET", "/api/remote");

export const apiRemoteSave = (cfg: { url: string; user: string; password: string; companyId: number; enabled: boolean }) =>
  api<RemoteSyncConfig & { ok: boolean }>("PUT", "/api/remote", cfg);

export const apiRemotePull = () =>
  api<{ synced: boolean; source: string; connections: Connection[]; revision: number }>("POST", "/api/remote/pull");

export const apiRemotePush = () =>
  api<{ synced: boolean; revision: number }>("POST", "/api/remote/push");
