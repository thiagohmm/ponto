import { useEffect, useState } from "react";
import { apiSchemas, apiTables } from "../api";
import type { SchemaNode } from "../api";
import { theme, Loading } from "../ui";

/** Schema browser: schemas → tables/views → columns. */
export function SchemaTree(props: {
  connId: string;
  onOpenTable: (schema: string, table: string, tableType: string) => void;
}) {
  const [schemas, setSchemas] = useState<SchemaNode[]>([]);
  const [expanded, setExpanded] = useState<string | null>(null);
  const [tables, setTables] = useState<Record<string, SchemaNode[]>>({});
  const [err, setErr] = useState<string | null>(null);

  useEffect(() => {
    setSchemas([]); setTables({}); setErr(null); setExpanded(null);
    if (!props.connId) return;
    apiSchemas(props.connId).then(r => {
      setSchemas(r.schemas);
      // auto-expand "public" (or the first schema)
      const preferred = r.schemas.find(x => x.name === "public" || x.name === "dbo") ?? r.schemas[0];
      if (preferred) toggle(preferred.name);
    }).catch(e => setErr(e.message));
  }, [props.connId]);

  const toggle = async (schema: string) => {
    if (expanded === schema) { setExpanded(null); return; }
    setExpanded(schema);
    if (!tables[schema]) {
      try {
        const r = await apiTables(props.connId, schema);
        setTables(t => ({ ...t, [schema]: r.tables }));
      } catch (e: any) { setErr(e.message); }
    }
  };

  if (!props.connId) {
    return <div style={{ width: 260, background: "#fff", borderRight: `1px solid ${theme.border}`, padding: 12, color: theme.muted, fontSize: 12 }}>
      Selecione uma conexão para navegar os objetos.
    </div>;
  }

  return (
    <div style={{ width: 280, minWidth: 220, background: "#fff", borderRight: `1px solid ${theme.border}`, overflow: "auto", padding: "10px 0", fontSize: 13 }}>
      <div style={{ padding: "0 12px 8px", fontSize: 11, fontWeight: 700, color: theme.muted, textTransform: "uppercase", letterSpacing: 0.5 }}>
        Objetos
      </div>
      {err && <div style={{ color: theme.danger, fontSize: 12, padding: "0 12px 8px" }}>{err}</div>}
      {schemas.length === 0 && !err && <Loading msg="Carregando schemas…" />}
      {schemas.map(s => (
        <div key={s.name}>
          <button
            onClick={() => toggle(s.name)}
            style={{ width: "100%", textAlign: "left", background: "none", border: "none", cursor: "pointer", padding: "5px 12px", fontWeight: 600, fontSize: 13, color: theme.text, display: "flex", gap: 6, alignItems: "center" }}>
            <span style={{ color: theme.muted, width: 10 }}>{expanded === s.name ? "▾" : "▸"}</span>
            <span>🗄️</span><span>{s.name}</span>
          </button>
          {expanded === s.name && (
            <div style={{ paddingLeft: 14 }}>
              {(tables[s.name] ?? []).map(t => (
                <button
                  key={t.name}
                  onClick={() => props.onOpenTable(s.name, t.name, t.type ?? "TABLE")}
                  title={t.type}
                  style={{ width: "100%", textAlign: "left", background: "none", border: "none", cursor: "pointer", padding: "4px 12px", fontSize: 12, color: theme.text, display: "flex", gap: 6 }}>
                  <span style={{ color: theme.muted }}>{t.kind === "view" ? "👁" : "▤"}</span>
                  <span>{t.name}</span>
                </button>
              ))}
              {!tables[s.name] && <Loading msg="Carregando…" />}
            </div>
          )}
        </div>
      ))}
    </div>
  );
}
