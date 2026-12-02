import { useEffect, useMemo, useState } from "react";
import { apiSchemas, apiTables, apiColumns, apiPrimaryKeys } from "../api";
import type { SchemaNode, ColumnMeta } from "../api";
import { theme, Loading } from "../ui";
import { qualifiedTable, quoteIdent } from "../utils/sqlFormat";

export interface SchemaTreeProps {
  connId: string;
  dbType?: string;
  onOpenTable: (schema: string, table: string, tableType: string, initialTab?: "data" | "columns" | "keys" | "ddl") => void;
  onRunSql: (sql: string, title?: string) => void;
}

interface CtxMenu {
  x: number;
  y: number;
  schema: string;
  table: string;
  tableType: string;
}

/** CloudBeaver-style Schema Navigator: search, schemas → tables/views → columns, context menu. */
export function SchemaTree(props: SchemaTreeProps) {
  const { connId, dbType, onOpenTable, onRunSql } = props;
  const [schemas, setSchemas] = useState<SchemaNode[]>([]);
  const [expandedSchemas, setExpandedSchemas] = useState<Record<string, boolean>>({});
  const [expandedTables, setExpandedTables] = useState<Record<string, boolean>>({});
  const [tables, setTables] = useState<Record<string, SchemaNode[]>>({});
  const [columns, setColumns] = useState<Record<string, ColumnMeta[]>>({});
  const [pks, setPks] = useState<Record<string, string[]>>({});
  const [filter, setFilter] = useState("");
  const [collapsed, setCollapsed] = useState(false);
  const [err, setErr] = useState<string | null>(null);
  const [loadingSchemas, setLoadingSchemas] = useState(false);
  const [ctx, setCtx] = useState<CtxMenu | null>(null);

  const loadSchemas = () => {
    setSchemas([]); setTables({}); setColumns({}); setPks({});
    setExpandedSchemas({}); setExpandedTables({}); setErr(null);
    if (!connId) return;
    setLoadingSchemas(true);
    apiSchemas(connId)
      .then(r => {
        setSchemas(r.schemas);
        const preferred = r.schemas.find(x => x.name === "public" || x.name === "dbo") ?? r.schemas[0];
        if (preferred) toggleSchema(preferred.name, true);
      })
      .catch(e => setErr(e.message))
      .finally(() => setLoadingSchemas(false));
  };

  useEffect(() => { loadSchemas(); }, [connId]);

  useEffect(() => {
    if (!ctx) return;
    const close = () => setCtx(null);
    window.addEventListener("click", close);
    return () => window.removeEventListener("click", close);
  }, [ctx]);

  const toggleSchema = async (schema: string, forceOpen = false) => {
    const nextOpen = forceOpen ? true : !expandedSchemas[schema];
    setExpandedSchemas(prev => ({ ...prev, [schema]: nextOpen }));
    if (nextOpen && !tables[schema]) {
      try {
        const r = await apiTables(connId, schema);
        setTables(t => ({ ...t, [schema]: r.tables }));
      } catch (e: any) { setErr(e.message); }
    }
  };

  const toggleTableCols = async (schema: string, table: string) => {
    const key = `${schema}.${table}`;
    const nextOpen = !expandedTables[key];
    setExpandedTables(prev => ({ ...prev, [key]: nextOpen }));
    if (nextOpen && !columns[key]) {
      try {
        const [c, p] = await Promise.all([
          apiColumns(connId, schema, table),
          apiPrimaryKeys(connId, schema, table),
        ]);
        setColumns(prev => ({ ...prev, [key]: c.columns }));
        setPks(prev => ({ ...prev, [key]: p.primaryKeys }));
      } catch (e: any) { setErr(e.message); }
    }
  };

  const q = filter.trim().toLowerCase();
  const visibleSchemas = useMemo(() => {
    if (!q) return schemas;
    return schemas.filter(s => {
      if (s.name.toLowerCase().includes(q)) return true;
      const list = tables[s.name] ?? [];
      return list.some(t => t.name.toLowerCase().includes(q));
    });
  }, [schemas, tables, q]);

  const generateSql = async (kind: "select" | "count" | "insert" | "update" | "delete", schema: string, table: string) => {
    const fq = qualifiedTable(dbType, schema, table);
    if (kind === "count") {
      onRunSql(`SELECT COUNT(*) AS total\nFROM ${fq};`, `COUNT ${table}`);
      return;
    }
    let cols = columns[`${schema}.${table}`];
    if (!cols) {
      try {
        cols = (await apiColumns(connId, schema, table)).columns;
        setColumns(prev => ({ ...prev, [`${schema}.${table}`]: cols! }));
      } catch {
        cols = [];
      }
    }
    const colNames = cols.map(c => quoteIdent(dbType, c.name));
    if (kind === "select") {
      const proj = colNames.length ? colNames.join(", ") : "*";
      onRunSql(`SELECT ${proj}\nFROM ${fq}\nLIMIT 100;`, `SELECT ${table}`);
    } else if (kind === "insert") {
      const proj = colNames.join(", ");
      const vals = cols.map(c => c.nullable ? "NULL" : `/* ${c.name} */ ''`).join(", ");
      onRunSql(`INSERT INTO ${fq} (${proj})\nVALUES (${vals});`, `INSERT ${table}`);
    } else if (kind === "update") {
      const sets = cols.slice(0, 5).map(c => `  ${quoteIdent(dbType, c.name)} = /* valor */ ''`).join(",\n");
      const firstCol = colNames[0] || "id";
      onRunSql(`UPDATE ${fq}\nSET\n${sets}\nWHERE ${firstCol} = /* chave */;`, `UPDATE ${table}`);
    } else if (kind === "delete") {
      const firstCol = colNames[0] || "id";
      onRunSql(`DELETE FROM ${fq}\nWHERE ${firstCol} = /* chave */;`, `DELETE ${table}`);
    }
  };

  if (collapsed) {
    return (
      <div style={{
        width: 40, background: "linear-gradient(180deg, #312e81, #1e1b4b)",
        display: "flex", flexDirection: "column", alignItems: "center", paddingTop: 12,
      }}>
        <button
          onClick={() => setCollapsed(false)}
          title="Expandir Navegador de Objetos"
          style={{ border: "none", background: "rgba(255,255,255,.1)", borderRadius: 8, cursor: "pointer", fontSize: 13, color: "#c7d2fe", padding: "6px 8px" }}
        >
          ▸
        </button>
      </div>
    );
  }

  return (
    <div style={{
      width: "100%", minWidth: 0, background: "linear-gradient(180deg, #ffffff, #fbfcff)",
      display: "flex", flexDirection: "column", flex: 1,
      fontSize: 12, userSelect: "none", position: "relative",
    }}>
      <div style={{
        display: "flex", alignItems: "center", gap: 6, padding: "10px 12px",
        borderBottom: `1px solid ${theme.border}`,
        background: "linear-gradient(135deg, #1e1b4b, #312e81 70%)",
      }}>
        <span style={{ fontSize: 12, fontWeight: 800, color: "#fff", letterSpacing: 0.4, flex: 1 }}>
          🗄 Navegador
        </span>
        <button
          onClick={loadSchemas}
          title="Atualizar objetos"
          style={{ border: "none", background: "rgba(255,255,255,.1)", borderRadius: 6, cursor: "pointer", fontSize: 12, color: "#c7d2fe", padding: "3px 6px" }}
        >
          ↻
        </button>
        <button
          onClick={() => setCollapsed(true)}
          title="Recolher navegador"
          style={{ border: "none", background: "rgba(255,255,255,.1)", borderRadius: 6, cursor: "pointer", fontSize: 12, color: "#c7d2fe", padding: "3px 6px" }}
        >
          ◂
        </button>
      </div>

      <div style={{ padding: "10px 10px 8px", borderBottom: `1px solid ${theme.border}` }}>
        <input
          value={filter}
          onChange={e => setFilter(e.target.value)}
          placeholder="🔍  Filtrar tabelas ou schemas…"
          style={{
            width: "100%", boxSizing: "border-box", fontSize: 12.5, padding: "7px 10px",
            borderRadius: 9, border: `1px solid ${theme.borderStrong}`, outline: "none",
            background: "#f7f8fc", transition: "all .15s ease",
          }}
          onFocus={e => { e.target.style.borderColor = theme.accent; e.target.style.background = "#fff"; e.target.style.boxShadow = "0 0 0 3px rgba(79,70,229,.12)"; }}
          onBlur={e => { e.target.style.borderColor = theme.borderStrong; e.target.style.background = "#f7f8fc"; e.target.style.boxShadow = "none"; }}
        />
      </div>

      <div style={{ flex: 1, overflow: "auto", padding: "6px 0" }}>
        {err && <div style={{ color: theme.danger, fontSize: 11, padding: "4px 10px" }}>{err}</div>}
        {loadingSchemas && <Loading msg="Carregando schemas…" />}
        {!loadingSchemas && visibleSchemas.length === 0 && !err && (
          <div style={{ color: theme.muted, padding: 12, fontSize: 12 }}>Nenhum objeto encontrado.</div>
        )}
        {visibleSchemas.map(s => {
          const isOpen = !!expandedSchemas[s.name];
          const schemaTables = (tables[s.name] ?? []).filter(t =>
            !q || s.name.toLowerCase().includes(q) || t.name.toLowerCase().includes(q)
          );
          return (
            <div key={s.name}>
              <button
                onClick={() => toggleSchema(s.name)}
                style={{
                  width: "100%", textAlign: "left", background: "none", border: "none",
                  cursor: "pointer", padding: "6px 12px", fontWeight: 700, fontSize: 12.5,
                  color: theme.text, display: "flex", gap: 7, alignItems: "center", borderRadius: 7,
                }}
              >
                <span style={{ color: theme.muted, width: 10 }}>{isOpen ? "▾" : "▸"}</span>
                <span>🗄</span>
                <span style={{ overflow: "hidden", textOverflow: "ellipsis", whiteSpace: "nowrap" }}>{s.name}</span>
                {tables[s.name] && (
                  <span style={{ marginLeft: "auto", fontSize: 10, color: theme.muted }}>{schemaTables.length}</span>
                )}
              </button>

              {isOpen && (
                <div style={{ paddingLeft: 12 }}>
                  {!tables[s.name] && <Loading msg="Carregando…" />}
                  {schemaTables.map(t => {
                    const key = `${s.name}.${t.name}`;
                    const colsOpen = !!expandedTables[key];
                    const tCols = columns[key];
                    const tPks = new Set(pks[key] ?? []);
                    return (
                      <div key={t.name}>
                        <div
                          onContextMenu={e => {
                            e.preventDefault();
                            setCtx({ x: e.clientX, y: e.clientY, schema: s.name, table: t.name, tableType: t.type ?? "TABLE" });
                          }}
                          style={{
                            display: "flex", alignItems: "center", gap: 5, padding: "4px 10px",
                            borderRadius: 8, cursor: "pointer", margin: "1px 6px 1px 0",
                          }}
                          onMouseEnter={e => (e.currentTarget.style.background = "#eef0fd")}
                          onMouseLeave={e => (e.currentTarget.style.background = "transparent")}
                        >
                          <button
                            onClick={e => { e.stopPropagation(); toggleTableCols(s.name, t.name); }}
                            title="Expandir colunas"
                            style={{ border: "none", background: "none", cursor: "pointer", color: theme.muted, padding: "0 2px", width: 14, fontSize: 10 }}
                          >
                            {colsOpen ? "▾" : "▸"}
                          </button>
                          <div
                            onClick={() => onOpenTable(s.name, t.name, t.type ?? "TABLE", "data")}
                            style={{ flex: 1, display: "flex", alignItems: "center", gap: 5, minWidth: 0 }}
                            title={`${s.name}.${t.name} (${t.type ?? "TABLE"}) — clique para abrir dados, botão direito para opções`}
                          >
                            <span style={{ color: t.kind === "view" ? "#7c3aed" : theme.accent, fontSize: 11 }}>
                              {t.kind === "view" ? "👁" : "▤"}
                            </span>
                            <span style={{ overflow: "hidden", textOverflow: "ellipsis", whiteSpace: "nowrap", color: theme.text }}>
                              {t.name}
                            </span>
                          </div>
                        </div>

                        {colsOpen && (
                          <div style={{ paddingLeft: 24, paddingBottom: 4 }}>
                            {!tCols ? (
                              <div style={{ fontSize: 11, color: theme.muted, padding: "2px 4px" }}>Carregando colunas…</div>
                            ) : tCols.map(c => (
                              <div
                                key={c.name}
                                style={{
                                  display: "flex", alignItems: "center", gap: 5, padding: "2px 6px",
                                  fontSize: 11, color: theme.text, borderRadius: 5,
                                }}
                                onMouseEnter={e => (e.currentTarget.style.background = "#eef0fd")}
                                onMouseLeave={e => (e.currentTarget.style.background = "transparent")}
                                title={`${c.name}: ${c.type}${c.nullable ? " (NULL)" : " (NOT NULL)"}`}
                              >
                                <span style={{ width: 14, textAlign: "center", fontSize: 10 }}>
                                  {tPks.has(c.name) ? "🔑" : "•"}
                                </span>
                                <span style={{ overflow: "hidden", textOverflow: "ellipsis", whiteSpace: "nowrap", flex: 1 }}>
                                  {c.name}
                                </span>
                                <span style={{ color: theme.muted, fontFamily: "monospace", fontSize: 10 }}>
                                  {c.type}
                                </span>
                              </div>
                            ))}
                          </div>
                        )}
                      </div>
                    );
                  })}
                </div>
              )}
            </div>
          );
        })}
      </div>

      {ctx && (
        <div
          onClick={e => e.stopPropagation()}
          style={{
            position: "fixed", left: ctx.x, top: ctx.y, zIndex: 1000,
            background: "#fff", border: `1px solid ${theme.border}`,
            borderRadius: 12, boxShadow: "0 14px 40px rgba(15,23,42,0.22)",
            minWidth: 220, padding: "5px 0", fontSize: 12,
          }}
        >
          <div style={{ padding: "5px 12px", fontWeight: 700, fontSize: 11, color: theme.muted, borderBottom: `1px solid ${theme.border}` }}>
            {ctx.schema}.{ctx.table}
          </div>
          {[
            { label: "▤ Ver Dados", fn: () => onOpenTable(ctx.schema, ctx.table, ctx.tableType, "data") },
            { label: "⚙ Colunas e Estrutura", fn: () => onOpenTable(ctx.schema, ctx.table, ctx.tableType, "columns") },
            { label: "🔑 Chaves e Índices", fn: () => onOpenTable(ctx.schema, ctx.table, ctx.tableType, "keys") },
            { label: "</> Ver DDL (CREATE TABLE)", fn: () => onOpenTable(ctx.schema, ctx.table, ctx.tableType, "ddl") },
          ].map(item => (
            <button
              key={item.label}
              onClick={() => { item.fn(); setCtx(null); }}
              style={menuBtnStyle}
              onMouseEnter={e => (e.currentTarget.style.background = "#eff6ff")}
              onMouseLeave={e => (e.currentTarget.style.background = "transparent")}
            >
              {item.label}
            </button>
          ))}
          <div style={{ borderTop: `1px solid ${theme.border}`, margin: "4px 0" }} />
          {[
            { label: "Gerar SQL → SELECT", fn: () => generateSql("select", ctx.schema, ctx.table) },
            { label: "Gerar SQL → COUNT(*)", fn: () => generateSql("count", ctx.schema, ctx.table) },
            { label: "Gerar SQL → INSERT", fn: () => generateSql("insert", ctx.schema, ctx.table) },
            { label: "Gerar SQL → UPDATE", fn: () => generateSql("update", ctx.schema, ctx.table) },
            { label: "Gerar SQL → DELETE", fn: () => generateSql("delete", ctx.schema, ctx.table) },
          ].map(item => (
            <button
              key={item.label}
              onClick={() => { item.fn(); setCtx(null); }}
              style={menuBtnStyle}
              onMouseEnter={e => (e.currentTarget.style.background = "#eff6ff")}
              onMouseLeave={e => (e.currentTarget.style.background = "transparent")}
            >
              {item.label}
            </button>
          ))}
          <div style={{ borderTop: `1px solid ${theme.border}`, margin: "4px 0" }} />
          <button
            onClick={() => {
              navigator.clipboard?.writeText(qualifiedTable(dbType, ctx.schema, ctx.table));
              setCtx(null);
            }}
            style={menuBtnStyle}
            onMouseEnter={e => (e.currentTarget.style.background = "#eff6ff")}
            onMouseLeave={e => (e.currentTarget.style.background = "transparent")}
          >
            📋 Copiar nome qualificado
          </button>
        </div>
      )}
    </div>
  );
}

const menuBtnStyle: React.CSSProperties = {
  display: "block", width: "100%", textAlign: "left", background: "transparent",
  border: "none", padding: "6px 12px", cursor: "pointer", fontSize: 12, color: theme.text,
};
