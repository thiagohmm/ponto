import { useCallback, useEffect, useMemo, useRef, useState } from "react";
import {
  apiListConnections, apiCreateConnection, apiUpdateConnection, apiDeleteConnection,
  apiTestConnection, apiRemotePush,
} from "../api";
import type { Connection, ConnectionDraft } from "../api";
import { theme, Btn, Card, inputStyle, ErrorBanner, Badge } from "../ui";
import { PanelResizer, loadStoredNumber, storeNumber } from "../components/Resizable";
import { ConnectionForm, connectionToDraft, emptyDraft } from "../components/ConnectionForm";
import { SchemaTree } from "./SchemaTree";
import { SqlEditorTab } from "./SqlEditorTab";
import { TableTab } from "./TableTab";

export type View =
  | { kind: "connections" }
  | { kind: "workspace"; connId: string };

export interface EditorProps {
  view: View;
  goConnections: () => void;
  openWorkspace: (connId: string) => void;
  syncRefreshKey?: number;
}

type WorkspaceTab =
  | { id: string; kind: "sql"; title: string; initialSql?: string }
  | {
      id: string;
      kind: "table";
      title: string;
      schema: string;
      table: string;
      tableType: string;
      initialSubTab?: "data" | "columns" | "keys" | "ddl";
      initialWhere?: string;
    };

const ENV_COLOR: Record<string, string> = {
  PROD: "#e41c15",
  HOMOLOG: "#b45309",
  DEV: "#007aff",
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
  const { view, goConnections, openWorkspace } = props;
  const [connections, setConnections] = useState<Connection[]>([]);
  const [connId, setConnId] = useState<string>(view.kind === "workspace" ? view.connId : "");
  const [sidebarWidth, setSidebarWidth] = useState(() => loadStoredNumber("ponto-sql-sidebar-width", 320));
  const sidebarStart = useRef(sidebarWidth);
  const sidebarWidthRef = useRef(sidebarWidth);
  const conn = useMemo(() => connections.find(c => c.id === connId) ?? null, [connections, connId]);

  // --- connection list & form state
  const [editingId, setEditingId] = useState<string | null>(null);
  const [formKey, setFormKey] = useState(0);
  const [formOpen, setFormOpen] = useState(false);
  const [draft, setDraft] = useState<ConnectionDraft>(() => emptyDraft("POSTGRESQL"));
  const [listErr, setListErr] = useState<string | null>(null);
  const [testingId, setTestingId] = useState<string | null>(null);
  const [testResult, setTestResult] = useState<{ ok: boolean; text: string } | null>(null);

  // --- workspace multi-tab state (CloudBeaver style)
  const [tabs, setTabs] = useState<WorkspaceTab[]>([
    { id: "sql-1", kind: "sql", title: "SQL-1", initialSql: "SELECT 1;" },
  ]);
  const [activeTabId, setActiveTabId] = useState<string>("sql-1");
  const [sqlSeq, setSqlSeq] = useState(2);

  const reload = useCallback(async () => {
    try {
      const res = await apiListConnections();
      setConnections(res.connections);
      if (!connId && res.connections.length === 1) setConnId(res.connections[0].id);
    } catch (e: any) { setListErr(e.message); }
  }, [connId]);

  useEffect(() => { reload(); }, []);

  // Reload when sync refreshes connections (e.g. after pull from server)
  const lastSyncKey = useRef(props.syncRefreshKey);
  useEffect(() => {
    if (props.syncRefreshKey !== undefined && props.syncRefreshKey !== lastSyncKey.current) {
      lastSyncKey.current = props.syncRefreshKey;
      reload();
    }
  }, [props.syncRefreshKey, reload]);

  // Debounced auto-push when connections change locally
  const pushTimer = useRef<ReturnType<typeof setTimeout> | null>(null);
  const scheduleAutoPush = useCallback(() => {
    if (pushTimer.current) clearTimeout(pushTimer.current);
    pushTimer.current = setTimeout(() => {
      apiRemotePush().catch(() => {});
    }, 250);
  }, []);

  useEffect(() => {
    if (view.kind === "workspace" && view.connId !== connId) {
      setConnId(view.connId);
    }
  }, [view]);

  const resetForm = (nextDraft = emptyDraft("POSTGRESQL"), nextEditId: string | null = null) => {
    setEditingId(nextEditId);
    setDraft(nextDraft);
    setFormKey(k => k + 1);
  };

  const openForm = (nextDraft: ConnectionDraft, nextEditId: string | null = null) => {
    resetForm(nextDraft, nextEditId);
    setFormOpen(true);
  };

  const closeForm = () => {
    setFormOpen(false);
    resetForm();
  };

  useEffect(() => {
    if (!formOpen) return;
    const onKey = (e: KeyboardEvent) => { if (e.key === "Escape") closeForm(); };
    window.addEventListener("keydown", onKey);
    return () => window.removeEventListener("keydown", onKey);
  }, [formOpen]);

  const saveConnection = async (next: ConnectionDraft, openAfter: boolean) => {
    setListErr(null);
    setTestResult(null);
    const saved = editingId
      ? await apiUpdateConnection(editingId, next)
      : await apiCreateConnection(next);
    await reload();
    scheduleAutoPush();
    setConnId(saved.id);
    setFormOpen(false);
    resetForm(emptyDraft(saved.type), null);
    if (openAfter) openWorkspace(saved.id);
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

  const openSqlTab = (initialSql = "", title?: string) => {
    const id = `sql-${Date.now()}-${sqlSeq}`;
    const label = title || `SQL-${sqlSeq}`;
    setSqlSeq(s => s + 1);
    setTabs(prev => [...prev, { id, kind: "sql", title: label, initialSql }]);
    setActiveTabId(id);
  };

  const openTableTab = (
    schema: string,
    table: string,
    tableType: string,
    initialSubTab: "data" | "columns" | "keys" | "ddl" = "data",
    initialWhere?: string,
  ) => {
    // Reuse existing tab if same table and no custom filter
    if (!initialWhere) {
      const existing = tabs.find(t => t.kind === "table" && t.schema === schema && t.table === table && !t.initialWhere);
      if (existing) {
        setActiveTabId(existing.id);
        return;
      }
    }
    const id = `tbl-${schema}.${table}-${Date.now()}`;
    const title = initialWhere ? `${table} (filtrado)` : `${schema}.${table}`;
    setTabs(prev => [...prev, { id, kind: "table", title, schema, table, tableType, initialSubTab, initialWhere }]);
    setActiveTabId(id);
  };

  const closeTab = (id: string) => {
    setTabs(prev => {
      const next = prev.filter(t => t.id !== id);
      if (next.length === 0) {
        const fresh: WorkspaceTab = { id: `sql-${Date.now()}`, kind: "sql", title: "SQL-1", initialSql: "" };
        setActiveTabId(fresh.id);
        return [fresh];
      }
      if (activeTabId === id) {
        setActiveTabId(next[next.length - 1].id);
      }
      return next;
    });
  };

  // ---------- render: connections manager ----------

  if (view.kind === "connections") {
    return (
      <>
      <Card className="ds-fade-up" style={{ maxWidth: 860, width: "100%", margin: "0 auto", padding: 26, overflowY: "auto", height: "fit-content" }}>
        <div style={{ display: "flex", alignItems: "center", justifyContent: "space-between", gap: 14, marginTop: 0 }}>
          <h2 style={{ marginTop: 0, fontSize: 24, fontWeight: 800, letterSpacing: -0.4 }}>Banco de dados</h2>
          <Btn
            variant="primary"
            style={{ padding: "9px 18px", fontSize: 14 }}
            onClick={() => openForm(emptyDraft("POSTGRESQL"))}
          >
            + Nova conexão
          </Btn>
        </div>
        <p style={{ color: theme.muted, fontSize: 13.5, lineHeight: 1.6, marginTop: 4 }}>
          Configure conexões locais ou remotas para Oracle, PostgreSQL, MySQL ou SQL Server — com suporte a
          URL JDBC, Oracle SID/Service/TNS/Role, SSL/TLS, Túnel SSH e Driver Properties (estilo CloudBeaver).
          Senhas e chaves privadas ficam no keychain do sistema.
        </p>

        <ErrorBanner msg={listErr} />

        {connections.length > 0 && (
          <div style={{ marginBottom: 18 }}>
            <h3 style={{ fontSize: 12, color: theme.muted, textTransform: "uppercase", letterSpacing: 0.6, margin: "0 0 10px" }}>
              Conexões ({connections.length})
            </h3>
            {connections.map(c => (
              <div key={c.id} style={{
                display: "flex", alignItems: "center", gap: 8, padding: "10px 12px",
                background: editingId === c.id ? theme.accentSoft : "#f5f5f7",
                border: `1px solid ${editingId === c.id ? theme.accent : theme.border}`,
                borderRadius: 12, marginBottom: 10, boxShadow: "0 1px 2px rgba(16,24,40,.04)",
              }}>
                <div style={{ flex: 1, minWidth: 0 }}>
                  <div style={{ fontWeight: 600, fontSize: 14, display: "flex", alignItems: "center", gap: 6, flexWrap: "wrap" }}>
                    <span>{c.name}</span>
                    <Badge>{c.type}</Badge>
                    {c.environment && <Badge color={ENV_COLOR[c.environment]}>{c.environment}</Badge>}
                    {c.ssl && <Badge color="#0f766e">SSL</Badge>}
                    {c.sshEnabled && <Badge color="#7c3aed">SSH</Badge>}
                    {c.readOnly && <Badge color="#6e6e73">RO</Badge>}
                    {c.type === "ORACLE" && c.oracleRole && c.oracleRole !== "NORMAL" && <Badge color="#b45309">{c.oracleRole}</Badge>}
                  </div>
                  <div style={{ color: theme.muted, fontSize: 12, fontFamily: "monospace", overflow: "hidden", textOverflow: "ellipsis", whiteSpace: "nowrap" }}>
                    {connectionSubtitle(c)}
                  </div>
                </div>
                <Btn variant="ghost" disabled={testingId === c.id} onClick={() => test(c.id)}>
                  {testingId === c.id ? "…" : "Testar"}
                </Btn>
                <Btn variant="ghost" onClick={() => openForm(connectionToDraft(c, false), c.id)}>Editar</Btn>
                <Btn variant="ghost" onClick={() => openForm(connectionToDraft(c, true))}>Duplicar</Btn>
                <Btn variant="soft" onClick={() => openWorkspace(c.id)}>Abrir</Btn>
                <Btn variant="danger" onClick={async () => {
                  if (confirm(`Remover a conexão "${c.name}"?`)) {
                    await apiDeleteConnection(c.id);
                    if (editingId === c.id) closeForm();
                    reload();
                    scheduleAutoPush();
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

      </Card>

      {formOpen && (
        <div className="modal-overlay" onClick={closeForm}>
          <div
            className="modal-card"
            role="dialog"
            aria-modal="true"
            aria-label={editingId ? "Editar conexão" : "Nova conexão"}
            onClick={e => e.stopPropagation()}
          >
            <div className="modal-head">
              <div className="modal-sub" style={{ marginTop: 2 }}>Oracle · PostgreSQL · MySQL · SQL Server</div>
              <button className="modal-close" onClick={closeForm} title="Fechar" aria-label="Fechar">✕</button>
            </div>
            <div className="modal-body">
              <ConnectionForm
                key={formKey}
                initial={draft}
                editingId={editingId}
                onSave={saveConnection}
                onCancel={closeForm}
              />
            </div>
          </div>
        </div>
      )}
      </>
    );
  }

  // ---------- render: CloudBeaver-style multi-tab workspace ----------

  return (
    <div style={{ display: "flex", flexDirection: "column", height: "100%", minHeight: 0 }}>
      {/* Top Connection Bar */}
      <div style={{
        display: "flex", alignItems: "center", gap: 8, padding: "7px 14px",
        borderBottom: `1px solid ${theme.border}`,
        background: "#ffffff",
      }}>
        <Btn variant="ghost" onClick={goConnections} style={{ padding: "4px 10px", fontSize: 12 }}>
          ← Conexões
        </Btn>
        <select
          style={{ ...inputStyle, width: "auto", fontWeight: 600, fontSize: 12, padding: "4px 8px" }}
          value={connId}
          onChange={e => {
            const freshId = `sql-${Date.now()}`;
            setConnId(e.target.value);
            setTabs([{ id: freshId, kind: "sql", title: "SQL-1", initialSql: "SELECT 1;" }]);
            setActiveTabId(freshId);
          }}
        >
          {connections.map(c => <option key={c.id} value={c.id}>{c.name} ({c.type})</option>)}
        </select>
        {conn?.environment && <Badge color={ENV_COLOR[conn.environment]}>{conn.environment}</Badge>}
        {conn?.readOnly && <Badge color="#6e6e73">Somente leitura</Badge>}
        {conn?.sshEnabled && <Badge color="#7c3aed">SSH</Badge>}
        {conn?.ssl && <Badge color="#0f766e">SSL</Badge>}
        <div style={{ flex: 1 }} />
        <Btn variant="soft" onClick={() => openSqlTab("")} style={{ padding: "4px 10px", fontSize: 12 }}>
          ＋ Novo Editor SQL
        </Btn>
      </div>

      {/* Main Split: Persistent SchemaTree + Multi-Tab Panel */}
      <div style={{ flex: 1, display: "flex", minHeight: 0, overflow: "hidden" }}>
        <div style={{ width: sidebarWidth, minWidth: 180, maxWidth: 560, flexShrink: 0, display: "flex", flexDirection: "column", minHeight: 0, overflow: "hidden", borderRight: `1px solid ${theme.border}`, background: "#fff" }}>
          <SchemaTree
            connId={connId}
            dbType={conn?.type}
            onOpenTable={(schema, table, ttype, initialSubTab) => openTableTab(schema, table, ttype, initialSubTab)}
            onRunSql={(sql, title) => openSqlTab(sql, title)}
          />
        </div>
        <PanelResizer
          direction="vertical"
          onDragStart={() => { sidebarStart.current = sidebarWidth; }}
          onDelta={delta => {
            const next = Math.min(560, Math.max(180, sidebarStart.current + delta));
            sidebarWidthRef.current = next;
            setSidebarWidth(next);
          }}
          onDragEnd={() => storeNumber("ponto-sql-sidebar-width", sidebarWidthRef.current)}
        />

        <div style={{ flex: 1, display: "flex", flexDirection: "column", minWidth: 0, minHeight: 0 }}>
          {/* Tab Strip */}
          <div style={{
            display: "flex", alignItems: "flex-end", gap: 4, padding: "8px 10px 0",
            background: "#ffffff", borderBottom: `1px solid ${theme.border}`,
            overflowX: "auto", flexShrink: 0,
          }}>
            {tabs.map(t => {
              const active = t.id === activeTabId;
              return (
                <div
                  key={t.id}
                  onClick={() => setActiveTabId(t.id)}
                  style={{
                    display: "inline-flex", alignItems: "center", gap: 6,
                    padding: "7px 12px", borderRadius: "8px 8px 0 0", cursor: "pointer",
                    fontSize: 12, fontWeight: active ? 700 : 500,
                    background: active ? "#fff" : "rgba(255,255,255,.45)",
                    color: active ? theme.accent : theme.muted,
                    border: active ? `1px solid ${theme.border}` : "1px solid transparent",
                    borderBottom: active ? "1px solid #fff" : "1px solid transparent",
                    boxShadow: active ? "0 -2px 6px rgba(16,24,40,.05)" : "none",
                    marginBottom: -1, whiteSpace: "nowrap", transition: "all .12s ease",
                  }}
                >
                  <span>{t.kind === "sql" ? "⚡" : t.tableType.toUpperCase().includes("VIEW") ? "👁" : "▤"}</span>
                  <span>{t.title}</span>
                  <button
                    onClick={e => { e.stopPropagation(); closeTab(t.id); }}
                    title="Fechar aba"
                    style={{
                      border: "none", background: "none", cursor: "pointer", color: theme.muted,
                      fontSize: 11, padding: "0 2px", lineHeight: 1,
                    }}
                  >
                    ✕
                  </button>
                </div>
              );
            })}
            <button
              onClick={() => openSqlTab("")}
              title="Nova aba SQL"
              style={{
                border: "none", background: "none", cursor: "pointer", color: theme.muted,
                fontSize: 14, padding: "4px 8px", fontWeight: 700,
              }}
            >
              ＋
            </button>
          </div>

          {/* Tab Contents (kept mounted so state/results/staging survive tab switches) */}
          <div style={{ flex: 1, minHeight: 0, minWidth: 0, position: "relative", overflow: "hidden" }}>
            {tabs.map(t => (
              <div
                key={t.id}
                className="ds-pane"
                style={{
                  display: t.id === activeTabId ? "flex" : "none",
                  height: "100%",
                  width: "100%",
                }}
              >
                {t.kind === "sql" ? (
                  <SqlEditorTab connId={connId} dbType={conn?.type} initialSql={t.initialSql} />
                ) : (
                  <TableTab
                    connId={connId}
                    dbType={conn?.type}
                    readOnlyConnection={conn?.readOnly}
                    schema={t.schema}
                    table={t.table}
                    tableType={t.tableType}
                    initialSubTab={t.initialSubTab}
                    initialWhere={t.initialWhere}
                    onOpenSql={(sql, title) => openSqlTab(sql, title)}
                    onOpenRelatedTable={(refSchema, refTable, refWhere) =>
                      openTableTab(refSchema, refTable, "TABLE", "data", refWhere)
                    }
                  />
                )}
              </div>
            ))}
          </div>
        </div>
      </div>
    </div>
  );
}
