import { useCallback, useEffect, useMemo, useState } from "react";
import {
  apiListConnections, apiCreateConnection, apiDeleteConnection,
  apiTestConnection, apiExecute,
} from "../api";
import type { Connection, QueryResult } from "../api";
import { theme, Btn, Card, Field, inputStyle, ErrorBanner, Badge } from "../ui";
import { ResultGrid } from "../components/ResultGrid";
import { SchemaTree } from "./SchemaTree";
import { TableData } from "./TableData";

const DB_TYPES = ["POSTGRESQL", "MYSQL", "ORACLE", "SQLSERVER"] as const;
const DEFAULT_PORTS: Record<string, number> = {
  POSTGRESQL: 5432, MYSQL: 3306, ORACLE: 1521, SQLSERVER: 1433,
};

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

export function Editor(props: EditorProps) {
  const { view } = props;
  const { goConnections, openEditor, openTable } = props;
  const [connections, setConnections] = useState<Connection[]>([]);
  const [connId, setConnId] = useState<string>(view.kind === "editor" ? view.connId : "");
  const conn = useMemo(() => connections.find(c => c.id === connId) ?? null, [connections, connId]);
  void conn;

  // --- connection form state
  const [form, setForm] = useState({ name: "", type: "POSTGRESQL", host: "127.0.0.1", port: 5432, database: "", user: "", password: "" });
  const [formErr, setFormErr] = useState<string | null>(null);
  const [testing, setTesting] = useState(false);
  const [testResult, setTestResult] = useState<string | null>(null);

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
    } catch (e: any) { setFormErr(e.message); }
  }, [connId]);

  useEffect(() => { reload(); }, []);

  useEffect(() => {
    if (view.kind === "editor" && view.connId !== connId) setConnId(view.connId);
  }, [view.kind, (view as any).connId]);

  const setFormType = (t: string) => setForm(f => ({ ...f, type: t, port: DEFAULT_PORTS[t] ?? f.port }));

  const saveConnection = async (asDefault: boolean) => {
    setFormErr(null); setTestResult(null);
    if (!form.name.trim() || !form.host.trim() || !form.user.trim()) {
      setFormErr("Preencha nome, host e usuário."); return;
    }
    try {
      const created = await apiCreateConnection({ ...form, port: Number(form.port) });
      await reload();
      setConnId(created.id);
      openEditor(created.id);
      setForm(f => ({ ...f, name: "", password: "" }));
      if (asDefault) { /* editor auto-selects */ }
    } catch (e: any) { setFormErr(e.message); }
  };

  const test = async (id: string) => {
    setTesting(true); setTestResult(null);
    try {
      const res = await apiTestConnection(id);
      setTestResult(res.ok ? "Conexão OK." : `Falha: ${res.error}`);
    } catch (e: any) { setTestResult(`Falha: ${e.message}`); }
    setTesting(false);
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
      <Card style={{ maxWidth: 640, margin: "0 auto", padding: 28 }}>
        <h2 style={{ marginTop: 0, fontSize: 20 }}>Banco de dados</h2>
        <p style={{ color: theme.muted, fontSize: 13, lineHeight: 1.5 }}>
          Adicione uma conexão ao seu banco local ou remoto — Oracle, PostgreSQL, MySQL ou SQL Server.
          Senhas ficam no keychain do sistema, nunca em arquivo.
        </p>

        {connections.length > 0 && (
          <div style={{ marginBottom: 16 }}>
            <h3 style={{ fontSize: 13, color: theme.muted, textTransform: "uppercase", letterSpacing: 0.5 }}>Conexões</h3>
            {connections.map(c => (
              <div key={c.id} style={{
                display: "flex", alignItems: "center", gap: 10, padding: "10px 12px",
                background: "#f8fafc", border: `1px solid ${theme.border}`, borderRadius: 8, marginBottom: 8,
              }}>
                <div style={{ flex: 1 }}>
                  <div style={{ fontWeight: 600, fontSize: 14 }}>{c.name} <Badge>{c.type}</Badge></div>
                  <div style={{ color: theme.muted, fontSize: 12, fontFamily: "monospace" }}>
                    {c.user}@{c.host}:{c.port}/{c.database}
                  </div>
                </div>
                <Btn variant="ghost" onClick={() => test(c.id)}>Testar</Btn>
                <Btn variant="soft" onClick={() => openEditor(c.id)}>Abrir</Btn>
                <Btn variant="danger" onClick={async () => {
                  if (confirm(`Remover a conexão "${c.name}"?`)) { await apiDeleteConnection(c.id); reload(); }
                }}>✕</Btn>
              </div>
            ))}
          </div>
        )}
        {testing && <div style={{ color: theme.muted, fontSize: 12 }}>Testando…</div>}
        {testResult && <div style={{ fontSize: 12, color: testResult.startsWith("Falha") ? theme.danger : theme.ok, marginBottom: 8 }}>{testResult}</div>}

        <h3 style={{ fontSize: 13, color: theme.muted, textTransform: "uppercase", letterSpacing: 0.5 }}>Nova conexão</h3>
        <div style={{ display: "grid", gridTemplateColumns: "1fr 1fr", gap: 10 }}>
          <Field label="Nome"><input style={inputStyle} value={form.name} onChange={e => setForm(f => ({ ...f, name: e.target.value }))} /></Field>
          <Field label="Tipo">
            <select style={inputStyle} value={form.type} onChange={e => setFormType(e.target.value)}>
              {DB_TYPES.map(t => <option key={t} value={t}>{t}</option>)}
            </select>
          </Field>
          <Field label="Host"><input style={inputStyle} value={form.host} onChange={e => setForm(f => ({ ...f, host: e.target.value }))} /></Field>
          <Field label="Porta"><input style={inputStyle} type="number" value={form.port} onChange={e => setForm(f => ({ ...f, port: Number(e.target.value) }))} /></Field>
          <Field label="Database"><input style={inputStyle} value={form.database} onChange={e => setForm(f => ({ ...f, database: e.target.value }))} placeholder="postgres" /></Field>
          <Field label="Usuário"><input style={inputStyle} value={form.user} onChange={e => setForm(f => ({ ...f, user: e.target.value }))} /></Field>
          <Field label="Senha"><input style={inputStyle} type="password" value={form.password} onChange={e => setForm(f => ({ ...f, password: e.target.value }))} placeholder="(guardada no keychain)" /></Field>
        </div>
        <ErrorBanner msg={formErr} />
        <div style={{ display: "flex", gap: 8 }}>
          <Btn onClick={() => saveConnection(true)}>Salvar e abrir</Btn>
          <Btn variant="ghost" onClick={() => setForm(f => ({ ...f, name: "", password: "" }))}>Cancelar</Btn>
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
