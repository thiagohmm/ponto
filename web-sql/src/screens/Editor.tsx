import { useCallback, useEffect, useMemo, useState } from "react";
import {
  apiListConnections, apiCreateConnection, apiUpdateConnection, apiDeleteConnection,
  apiTestConnection, apiExecute,
} from "../api";
import type { Connection, ConnectionDraft, QueryResult } from "../api";
import { theme, Btn, Card, inputStyle, ErrorBanner, Badge } from "../ui";
import { ResultGrid } from "../components/ResultGrid";
import { ConnectionForm, connectionToDraft, emptyDraft } from "../components/ConnectionForm";
import { SchemaTree } from "./SchemaTree";
import { TableData } from "./TableData";

export type View =
  | { kind: "connections" }
  | { kind: "editor"; connId: string }
  | { kind: "table"; connId: string; schema: string; table: string; tableType: string };

export interface EditorProps {
  view: View;
  goConnections: () => void;
  openEditor: (connId: string) => void;
  openTable: (connId: string, schema: string, table: string, tableType: string) => void;
}

const ENV_COLOR: Record<string, string> = {
  PROD: "#dc2626",
  HOMOLOG: "#b45309",
  DEV: "#2563eb",
};

function connectionSubtitle(c: Connection): string {
  if (c.connectionMode === "URL" || (c.type === "ORACLE" && c.oracleConnectBy === "CUSTOM")) {
    return c.jdbcUrl || "URL JDBC";
  }
  if (c.type === "ORACLE" && c.oracleConnectBy === "TNS") {
    return `${c.user ? c.user + "@" : ""}TNS:${c.database}`;
  }
  const inst = c.type === "SQLSERVER" && c.instanceName ? `\\${c.instanceName}` : "";
  const sep = c.type === "ORACLE" && c.oracleConnectBy === "SID" ? ":" : "/";
  return `${c.user ? c.user + "@" : ""}${c.host}${inst}:${c.port}${c.database ? sep + c.database : ""}`;
}

export function Editor(props: EditorProps) {
  const { view, goConnections, openEditor, openTable } = props;
  const [connections, setConnections] = useState<Connection[]>([]);
  const [connId, setConnId] = useState<string>(view.kind === "editor" ? view.connId : "");
  const conn = useMemo(() => connections.find(c => c.id === connId) ?? null, [connections, connId]);

  // --- connection list & form state
  const [editingId, setEditingId] = useState<string | null>(null);
  const [formKey, setFormKey] = useState(0);
  const [draft, setDraft] = useState<ConnectionDraft>(() => emptyDraft("POSTGRESQL"));
  const [listErr, setListErr] = useState<string | null>(null);
  const [testingId, setTestingId] = useState<string | null>(null);
  const [testResult, setTestResult] = useState<{ ok: boolean; text: string } | null>(null);

  // --- editor state
  const [sql, setSql] = useState("SELECT 1;");
  const [results, setResults] = useState<QueryResult[]>([]);
  const [elapsed, setElapsed] = useState<number | null>(null);
  const [running, setRunning] = useState(false);
  const [execErr, setExecErr] = useState<string | null>(null);

  const reload = useCallback(async () => {
    try {
      const res = await apiListConnections();
      setConnections(res.connections);
      if (!connId && res.connections.length === 1) setConnId(res.connections[0].id);
    } catch (e: any) { setListErr(e.message); }
  }, [connId]);

  useEffect(() => { reload(); }, []);

  useEffect(() => {
    if (view.kind === "editor" && view.connId !== connId) setConnId(view.connId);
  }, [view.kind, (view as any).connId]);

  const resetForm = (nextDraft = emptyDraft("POSTGRESQL"), nextEditId: string | null = null) => {
    setEditingId(nextEditId);
    setDraft(nextDraft);
    setFormKey(k => k + 1);
  };

  const saveConnection = async (next: ConnectionDraft, openAfter: boolean) => {
    setListErr(null);
    setTestResult(null);
    const saved = editingId
      ? await apiUpdateConnection(editingId, next)
      : await apiCreateConnection(next);
    await reload();
    setConnId(saved.id);
    resetForm(emptyDraft(saved.type), null);
    if (openAfter) openEditor(saved.id);
  };

  const test = async (id: string) => {
    setTestingId(id);
    setTestResult(null);
    try {
      const res = await apiTestConnection(id);
      if (res.ok) {
        const detail = [res.product, res.version?.split("\n")[0], res.elapsedMs != null ? `${res.elapsedMs} ms` : ""]
          .filter(Boolean).join(" · ");
        setTestResult({ ok: true, text: `Conexão OK${detail ? " — " + detail : "."}` });
      } else {
        setTestResult({ ok: false, text: `Falha: ${res.error}` });
      }
    } catch (e: any) {
      setTestResult({ ok: false, text: `Falha: ${e.message}` });
    }
    setTestingId(null);
  };

  const run = async () => {
    if (!connId) { setExecErr("Selecione ou crie uma conexão."); return; }
    setRunning(true); setExecErr(null); setResults([]);
    try {
      const res = await apiExecute(connId, sql);
      setResults(res.results);
      setElapsed(res.elapsedMs);
    } catch (e: any) {
      setExecErr(e.message);
    }
    setRunning(false);
  };

  // ---------- render ----------

  if (view.kind === "connections") {
    return (
      <Card style={{ maxWidth: 820, width: "100%", margin: "0 auto", padding: 24, overflowY: "auto" }}>
        <h2 style={{ marginTop: 0, fontSize: 20 }}>Banco de dados</h2>
        <p style={{ color: theme.muted, fontSize: 13, lineHeight: 1.5 }}>
          Configure conexões locais ou remotas para Oracle, PostgreSQL, MySQL ou SQL Server — com suporte a
          URL JDBC, Oracle SID/Service/TNS/Role, SSL/TLS, Túnel SSH e Driver Properties (estilo CloudBeaver).
          Senhas e chaves privadas ficam no keychain do sistema.
        </p>

        <ErrorBanner msg={listErr} />

        {connections.length > 0 && (
          <div style={{ marginBottom: 18 }}>
            <h3 style={{ fontSize: 12, color: theme.muted, textTransform: "uppercase", letterSpacing: 0.5 }}>
              Conexões ({connections.length})
            </h3>
            {connections.map(c => (
              <div key={c.id} style={{
                display: "flex", alignItems: "center", gap: 8, padding: "10px 12px",
                background: editingId === c.id ? "#eff6ff" : "#f8fafc",
                border: `1px solid ${editingId === c.id ? theme.accent : theme.border}`,
                borderRadius: 8, marginBottom: 8,
              }}>
                <div style={{ flex: 1, minWidth: 0 }}>
                  <div style={{ fontWeight: 600, fontSize: 14, display: "flex", alignItems: "center", gap: 6, flexWrap: "wrap" }}>
                    <span>{c.name}</span>
                    <Badge>{c.type}</Badge>
                    {c.environment && <Badge color={ENV_COLOR[c.environment]}>{c.environment}</Badge>}
                    {c.ssl && <Badge color="#0f766e">SSL</Badge>}
                    {c.sshEnabled && <Badge color="#7c3aed">SSH</Badge>}
                    {c.readOnly && <Badge color="#475569">RO</Badge>}
                    {c.type === "ORACLE" && c.oracleRole && c.oracleRole !== "NORMAL" && <Badge color="#b45309">{c.oracleRole}</Badge>}
                  </div>
                  <div style={{ color: theme.muted, fontSize: 12, fontFamily: "monospace", overflow: "hidden", textOverflow: "ellipsis", whiteSpace: "nowrap" }}>
                    {connectionSubtitle(c)}
                  </div>
                </div>
                <Btn variant="ghost" disabled={testingId === c.id} onClick={() => test(c.id)}>
                  {testingId === c.id ? "…" : "Testar"}
                </Btn>
                <Btn variant="ghost" onClick={() => resetForm(connectionToDraft(c, false), c.id)}>Editar</Btn>
                <Btn variant="ghost" onClick={() => resetForm(connectionToDraft(c, true), null)}>Duplicar</Btn>
                <Btn variant="soft" onClick={() => openEditor(c.id)}>Abrir</Btn>
                <Btn variant="danger" onClick={async () => {
                  if (confirm(`Remover a conexão "${c.name}"?`)) {
                    await apiDeleteConnection(c.id);
                    if (editingId === c.id) resetForm();
                    reload();
                  }
                }}>✕</Btn>
              </div>
            ))}
          </div>
        )}

        {testResult && (
          <div style={{
            fontSize: 12, padding: "8px 12px", borderRadius: 6, marginBottom: 12,
            background: testResult.ok ? "#dcfce7" : theme.dangerSoft,
            color: testResult.ok ? theme.ok : theme.danger,
          }}>
            {testResult.text}
          </div>
        )}

        <div style={{ borderTop: `1px solid ${theme.border}`, paddingTop: 16 }}>
          <ConnectionForm
            key={formKey}
            initial={draft}
            editingId={editingId}
            onSave={saveConnection}
            onCancel={() => resetForm()}
          />
        </div>
      </Card>
    );
  }

  // editor / table
  const isTableView = view.kind === "table";
  return (
    <div style={{ display: "flex", height: "100%" }}>
      {!isTableView && <SchemaTree connId={connId} onOpenTable={(schema, table, ttype) => openTable(connId, schema, table, ttype)} />}
      <div style={{ flex: 1, display: "flex", flexDirection: "column", minWidth: 0 }}>
        {isTableView ? (
          <TableData connId={view.connId} schema={(view as any).schema} table={(view as any).table}
                     tableType={(view as any).tableType} onBack={() => openEditor(view.connId)} />
        ) : (
          <>
            <div style={{ display: "flex", alignItems: "center", gap: 10, padding: "10px 16px", borderBottom: `1px solid ${theme.border}`, background: "#fff" }}>
              <Btn variant="ghost" onClick={goConnections}>← Conexões</Btn>
              <select style={{ ...inputStyle, width: "auto", fontWeight: 600 }} value={connId}
                      onChange={e => setConnId(e.target.value)}>
                {connections.map(c => <option key={c.id} value={c.id}>{c.name} ({c.type})</option>)}
              </select>
              {conn?.environment && <Badge color={ENV_COLOR[conn.environment]}>{conn.environment}</Badge>}
              {conn?.readOnly && <Badge color="#475569">Somente leitura</Badge>}
              {conn?.sshEnabled && <Badge color="#7c3aed">SSH</Badge>}
              <div style={{ flex: 1 }} />
              <Btn onClick={run} disabled={running} style={{ opacity: running ? 0.6 : 1 }}>{running ? "Executando…" : "Executar ▸"}</Btn>
              <Btn variant="ghost" onClick={async () => {
                if (!results.length) return;
                const r = results.find(x => x.type === "select");
                if (!r?.rows) return;
                await import("../api").then(m => m.apiExport("csv", r.labels ?? [], r.rows ?? []));
              }}>CSV</Btn>
            </div>

            <textarea
              value={sql}
              onChange={e => setSql(e.target.value)}
              spellCheck={false}
              onKeyDown={e => {
                if ((e.metaKey || e.ctrlKey) && e.key === "Enter") { e.preventDefault(); run(); }
              }}
              placeholder="-- Digite SQL aqui. ⌘/Ctrl+Enter executa."
              style={{
                flex: 1, resize: "none", border: "none", outline: "none",
                background: theme.codeBg, color: theme.codeText,
                fontFamily: "ui-monospace, Menlo, Consolas, monospace", fontSize: 14, lineHeight: 1.55,
                padding: "16px 18px", boxSizing: "border-box",
              }}
            />

            <ErrorBanner msg={execErr} />
            {elapsed !== null && (
              <div style={{ padding: "4px 16px", fontSize: 11, color: theme.muted, background: "#fff", borderTop: `1px solid ${theme.border}` }}>
                {elapsed} ms · {results.length} statement{results.length === 1 ? "" : "s"}
              </div>
            )}
            <div style={{ flex: 1.2, overflow: "auto", background: "#fff", borderTop: `1px solid ${theme.border}` }}>
              {results.length === 0 && !running && (
                <div style={{ color: theme.muted, padding: 20, fontSize: 13 }}>
                  Resultados aparecerão aqui após executar.
                </div>
              )}
              {results.map((r, i) => <ResultGrid key={i} result={r} />)}
            </div>
          </>
        )}
      </div>
    </div>
  );
}
