import { useState } from "react";
import { apiTableGroup } from "../api";
import type { AggregateSpec } from "../api";
import { theme, ErrorBanner } from "../ui";
import { groupRowsLocally } from "../utils/sqlFormat";

export interface GroupingPanelProps {
  columns: string[];
  rows: Record<string, unknown>[];
  /** If provided, executes server-side GROUP BY against the full table; otherwise groups loaded rows locally. */
  serverContext?: {
    connectionId: string;
    schema: string;
    table: string;
    where?: string;
  };
  initialGroupColumn?: string | null;
  onClose: () => void;
}

const AGG_FUNCS: AggregateSpec["func"][] = ["COUNT", "SUM", "AVG", "MIN", "MAX"];

export function GroupingPanel(props: GroupingPanelProps) {
  const { columns, rows, serverContext, initialGroupColumn, onClose } = props;
  const [groupCols, setGroupCols] = useState<string[]>(initialGroupColumn ? [initialGroupColumn] : []);
  const [aggs, setAggs] = useState<AggregateSpec[]>([{ func: "COUNT", column: "*" }]);
  const [result, setResult] = useState<{ columns: string[]; rows: Record<string, unknown>[]; sql?: string } | null>(null);
  const [loading, setLoading] = useState(false);
  const [err, setErr] = useState<string | null>(null);

  const toggleGroupCol = (col: string) => {
    setGroupCols(prev => prev.includes(col) ? prev.filter(c => c !== col) : [...prev, col]);
  };

  const addAgg = () => {
    setAggs(prev => [...prev, { func: "SUM", column: columns[0] ?? "*" }]);
  };

  const updateAgg = (idx: number, patch: Partial<AggregateSpec>) => {
    setAggs(prev => prev.map((a, i) => (i === idx ? { ...a, ...patch } : a)));
  };

  const removeAgg = (idx: number) => {
    setAggs(prev => prev.filter((_, i) => i !== idx));
  };

  const runGroup = async () => {
    if (groupCols.length === 0) {
      setErr("Selecione ao menos uma coluna para agrupar.");
      return;
    }
    setErr(null);
    if (serverContext) {
      setLoading(true);
      try {
        const res = await apiTableGroup({
          connectionId: serverContext.connectionId,
          schema: serverContext.schema,
          table: serverContext.table,
          where: serverContext.where,
          groupBy: groupCols,
          aggregates: aggs,
          limit: 200,
        });
        setResult({ columns: res.columns, rows: res.rows, sql: res.executedSql });
      } catch (e: any) {
        setErr(e.message);
      }
      setLoading(false);
    } else {
      const local = groupRowsLocally(rows, groupCols, aggs);
      setResult(local);
    }
  };

  return (
    <div className="ds-pane" style={{
      width: 340, minWidth: 280, maxWidth: 460, background: "#fff",
      borderLeft: `1px solid ${theme.border}`, fontSize: 12,
    }}>
      <div style={{
        display: "flex", alignItems: "center", gap: 8, padding: "8px 10px",
        borderBottom: `1px solid ${theme.border}`, background: "#f5f5f7", fontWeight: 700,
        flexShrink: 0,
      }}>
        <span style={{ flex: 1 }}>Agrupamento (GROUP BY)</span>
        <span style={{ fontSize: 10, color: theme.muted, fontWeight: 500 }}>
          {serverContext ? "Servidor" : "Local"}
        </span>
        <button onClick={onClose} style={{ border: "none", background: "none", cursor: "pointer", color: theme.muted }}>✕</button>
      </div>

      <div style={{ padding: 10, borderBottom: `1px solid ${theme.border}`, display: "flex", flexDirection: "column", gap: 8, flexShrink: 0 }}>
        <div>
          <div style={{ fontSize: 11, fontWeight: 600, color: theme.muted, marginBottom: 4 }}>Agrupar por colunas</div>
          <div style={{ display: "flex", flexWrap: "wrap", gap: 4, maxHeight: 90, overflow: "auto" }}>
            {columns.map(col => {
              const active = groupCols.includes(col);
              return (
                <button
                  key={col}
                  onClick={() => toggleGroupCol(col)}
                  style={{
                    fontSize: 11, padding: "2px 8px", borderRadius: 99, cursor: "pointer",
                    border: `1px solid ${active ? theme.accent : theme.borderStrong}`,
                    background: active ? theme.accentSoft : "#fff",
                    color: active ? theme.accent : theme.text,
                    fontWeight: active ? 600 : 400,
                  }}
                >
                  {col}
                </button>
              );
            })}
          </div>
        </div>

        <div>
          <div style={{ display: "flex", alignItems: "center", marginBottom: 4 }}>
            <span style={{ fontSize: 11, fontWeight: 600, color: theme.muted, flex: 1 }}>Funções agregadas</span>
            <button onClick={addAgg} style={{ fontSize: 11, border: "none", background: "none", color: theme.accent, cursor: "pointer", fontWeight: 600 }}>
              + Adicionar
            </button>
          </div>
          {aggs.map((a, idx) => (
            <div key={idx} style={{ display: "flex", gap: 4, marginBottom: 4 }}>
              <select
                value={a.func}
                onChange={e => updateAgg(idx, { func: e.target.value as AggregateSpec["func"] })}
                style={{ fontSize: 11, padding: "3px 6px", borderRadius: 4, border: `1px solid ${theme.borderStrong}` }}
              >
                {AGG_FUNCS.map(fn => <option key={fn} value={fn}>{fn}</option>)}
              </select>
              <select
                value={a.column}
                onChange={e => updateAgg(idx, { column: e.target.value })}
                style={{ flex: 1, fontSize: 11, padding: "3px 6px", borderRadius: 4, border: `1px solid ${theme.borderStrong}` }}
              >
                {a.func === "COUNT" && <option value="*">* (todas)</option>}
                {columns.map(c => <option key={c} value={c}>{c}</option>)}
              </select>
              {aggs.length > 1 && (
                <button onClick={() => removeAgg(idx)} style={{ border: "none", background: "none", color: theme.danger, cursor: "pointer" }}>✕</button>
              )}
            </div>
          ))}
        </div>

        <button
          onClick={runGroup}
          disabled={loading}
          style={{
            padding: "6px 10px", borderRadius: 6, border: "none",
            background: theme.accent, color: "#fff", fontWeight: 600, fontSize: 12, cursor: "pointer",
          }}
        >
          {loading ? "Agrupando…" : "Executar Agrupamento"}
        </button>

        <ErrorBanner msg={err} />
      </div>

      <div className="ds-scroll" style={{ padding: 8 }}>
        {!result ? (
          <div style={{ color: theme.muted, fontSize: 11, padding: 8 }}>
            Escolha uma ou mais colunas e clique em <b>Executar Agrupamento</b> para ver contagens e agregações.
          </div>
        ) : (
          <>
            <div style={{ fontSize: 11, color: theme.muted, marginBottom: 6 }}>
              {result.rows.length} grupo(s)
            </div>
            <table style={{ borderCollapse: "collapse", width: "100%", fontSize: 11, fontFamily: "monospace" }}>
              <thead>
                <tr>
                  {result.columns.map(c => (
                    <th key={c} style={{ textAlign: "left", padding: "4px 6px", borderBottom: `1px solid ${theme.border}`, background: "#f5f5f7", position: "sticky", top: 0 }}>
                      {c}
                    </th>
                  ))}
                </tr>
              </thead>
              <tbody>
                {result.rows.map((r, i) => (
                  <tr key={i} style={{ background: i % 2 ? "#f5f5f7" : "#fff" }}>
                    {result.columns.map(c => (
                      <td key={c} style={{ padding: "3px 6px", borderBottom: `1px solid ${theme.border}`, maxWidth: 160, overflow: "hidden", textOverflow: "ellipsis", whiteSpace: "nowrap" }}>
                        {r[c] == null ? <span style={{ color: theme.muted, fontStyle: "italic" }}>NULL</span> : String(r[c])}
                      </td>
                    ))}
                  </tr>
                ))}
              </tbody>
            </table>
          </>
        )}
      </div>
    </div>
  );
}
