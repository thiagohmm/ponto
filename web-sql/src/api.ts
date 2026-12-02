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

export const apiExecute = (connectionId: string, sql: string) =>
  api<ExecuteResponse>("POST", "/api/execute", { connectionId, sql });

export interface SchemaNode { kind: string; name: string; schema?: string; type?: string; columns?: any[]; children?: SchemaNode[]; }
export const apiSchemas = (connectionId: string) =>
  api<{ schemas: SchemaNode[] }>("GET", `/api/schema/${connectionId}/schemas`);

export const apiTables = (connectionId: string, schema: string) =>
  api<{ tables: SchemaNode[] }>("GET", `/api/schema/${connectionId}/${encodeURIComponent(schema)}/tables`);

export interface Column { name: string; type: string; sqlType: number; nullable: boolean; position: number; }
export const apiColumns = (connectionId: string, schema: string, table: string) =>
  api<{ columns: Column[] }>("GET",
    `/api/schema/${connectionId}/${encodeURIComponent(schema)}/${encodeURIComponent(table)}/columns`);

export const apiPrimaryKeys = (connectionId: string, schema: string, table: string) =>
  api<{ primaryKeys: string[] }>("GET",
    `/api/schema/${connectionId}/${encodeURIComponent(schema)}/${encodeURIComponent(table)}/primary-keys`);

export interface TableData { rows: Record<string, unknown>[]; columns: string[]; rowCount: number; truncated: boolean; }
export const apiTableData = (connectionId: string, schema: string, table: string, limit = 100, offset = 0) =>
  api<TableData>("POST", "/api/table-data", { connectionId, schema, table, limit, offset });

export const apiUpdateRow = (connectionId: string, schema: string, table: string,
                              where: Record<string, unknown>, set: Record<string, unknown>) =>
  api<{ updated: number }>("POST", "/api/edit/update", { connectionId, schema, table, where, set });

export const apiInsertRow = (connectionId: string, schema: string, table: string,
                              row: Record<string, unknown>) =>
  api<{ inserted: number }>("POST", "/api/edit/insert", { connectionId, schema, table, row });

export const apiDeleteRow = (connectionId: string, schema: string, table: string,
                              where: Record<string, unknown>) =>
  api<{ deleted: number }>("POST", "/api/edit/delete", { connectionId, schema, table, where });

export const apiExport = (format: "csv" | "json", labels: string[], rows: Record<string, unknown>[]) =>
  fetch("/api/export", {
    method: "POST",
    headers: { "Content-Type": "application/json", "X-Ponto-Token": token },
    body: JSON.stringify({ format, labels, rows }),
  }).then(async res => {
    if (!res.ok) throw new Error(await res.text());
    const blob = await res.blob();
    const url = URL.createObjectURL(blob);
    const a = document.createElement("a");
    a.href = url;
    a.download = format === "csv" ? "resultado.csv" : "resultado.json";
    document.body.appendChild(a);
    a.click();
    a.remove();
    setTimeout(() => URL.revokeObjectURL(url), 5000);
  });
