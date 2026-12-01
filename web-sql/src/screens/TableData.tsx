import { useCallback, useEffect, useState } from "react";
import {
  apiTableData, apiUpdateRow, apiDeleteRow, apiInsertRow, apiColumns, apiPrimaryKeys,
} from "../api";
import type { TableData, Column } from "../api";
import { theme, Btn, ErrorBanner, Loading, Badge } from "../ui";

/**
 * Editable table view: fetch rows, inline-edit cells, add row, delete row.
 * Editing is safe: WHERE clauses are keyed by the row's primary key when known.
 */
export function TableData(props: {
  connId: string; schema: string; table: string; tableType: string; onBack: () => void;
}) {
  const { connId, schema, table, onBack } = props;
  const isView = props.tableType.toUpperCase() === "VIEW";

  const [data, setData] = useState<TableData | null>(null);
  const [cols, setCols] = useState<Column[]>([]);
  const [pks, setPks] = useState<string[]>([]);
  const [offset, setOffset] = useState(0);
  const [loading, setLoading] = useState(true);
  const [err, setErr] = useState<string | null>(null);
  const [editing, setEditing] = useState<Record<number, Record<string, unknown>>>({});
  const [draft, setDraft] = useState<Record<string, string> | null>(null);
  const [saving, setSaving] = useState<number | null>(null);
  const PAGE = 100;

  const reload = useCallback(async (off = offset) => {
    setLoading(true); setErr(null); setEditing({});
    try {
      const [d, c, p] = await Promise.all([
        apiTableData(connId, schema, table, PAGE, off),
        apiColumns(connId, schema, table),
        apiPrimaryKeys(connId, schema, table),
      ]);
      setData(d); setCols(c.columns); setPks(p.primaryKeys); setOffset(off);
    } catch (e: any) { setErr(e.message); }
    setLoading(false);
  }, [connId, schema, table, offset]);

  useEffect(() => { reload(0); }, [connId, schema, table]);

  const pkValues = (row: Record<string, unknown>) => {
    const where: Record<string, unknown> = {};
    for (const pk of pks) {
      if (row[pk] !== undefined && row[pk] !== null) where[pk] = row[pk];
    }
    return where;
  };

  const saveCell = async (i: number, field: string, value: unknown) => {
    const where = pkValues(data!.rows[i]);
    if (Object.keys(where).length === 0 && !isView) {
      // no primary key: only allow save when user provided full row match — keep simple: block
      setErr("Tabela sem chave primária: edição desabilitada para segurança."); return;
    }
    setSaving(i); setErr(null);
    try {
      await apiUpdateRow(connId, schema, table, where, { [field]: value });
      setEditing(e => { const n = { ...e }; delete n[i]; return n; });
      await reload(offset);
    } catch (e: any) { setErr(e.message); }
    setSaving(null);
  };

  const deleteRow = async (i: number) => {
    const where = pkValues(data!.rows[i]);
    if (Object.keys(where).length === 0) {
      setErr("Tabela sem chave primária: exclusão desabilitada para segurança."); return;
    }
    if (!confirm("Apagar esta linha?")) return;
    setSaving(i); setErr(null);
    try {
      await apiDeleteRow(connId, schema, table, where);
      await reload(offset);
    } catch (e: any) { setErr(e.message); }
    setSaving(null);
  };

  const startDraft = () => {
    const row: Record<string, string> = {};
    for (const c of cols) row[c.name] = "";
    setDraft(row);
    setErr(null);
  };

  const saveDraft = async () => {
    if (!draft) return;
    setSaving(-1); setErr(null);
    try {
      // only include columns with values
      const row: Record<string, string> = {};
      for (const [k, v] of Object.entries(draft)) if (v !== "") row[k] = v;
      await apiInsertRow(connId, schema, table, row);
      setDraft(null);
      await reload(offset);
    } catch (e: any) { setErr(e.message); }
    setSaving(null);
  };

  const cancelDraft = () => setDraft(null);


  return (
    <div style={{ display: "flex", flexDirection: "column", height: "100%" }}>
      <div style={{ display: "flex", alignItems: "center", gap: 10, padding: "10px 16px", borderBottom: `1px solid ${theme.border}`, background: "#fff" }}>
        <Btn variant="ghost" onClick={onBack}>← Editor</Btn>
        <div style={{ fontWeight: 700, fontSize: 14 }}>{schema}.{table}</div>
        <Badge>{isView ? "VIEW" : "TABLE"}</Badge>
        <div style={{ flex: 1 }} />
        {!isView && <Btn variant="soft" onClick={startDraft}>+ Nova linha</Btn>}
        <div style={{ fontSize: 12, color: theme.muted, fontFamily: "monospace" }}>
          {offset + 1}–{Math.min(offset + PAGE, data?.rowCount ?? 0)} de {data?.rowCount ?? 0}
        </div>
        <Btn variant="ghost" onClick={() => reload(Math.max(0, offset - PAGE))} disabled={offset === 0}>←</Btn>
        <Btn variant="ghost" onClick={() => reload(offset + PAGE)} disabled={!data || data.rows.length < PAGE}>→</Btn>
      </div>
      <ErrorBanner msg={err} />
      {loading ? <Loading msg="Carregando dados…" /> : !data || data.rows.length === 0 ? (
        <div style={{ color: theme.muted, padding: 20 }}>(tabela vazia)</div>
      ) : (
        <div style={{ overflow: "auto", flex: 1 }}>
          <table style={{ borderCollapse: "collapse", width: "100%", fontSize: 12 }}>
            <thead>
              <tr>
                <th style={{ textAlign: "right", color: theme.muted, padding: "4px 8px", borderBottom: `1px solid ${theme.border}`, background: "#fff", position: "sticky", top: 0, fontWeight: 500 }}>#</th>
                {data.columns.map(c => (
                  <th key={c} style={{ textAlign: "left", padding: "4px 8px", borderBottom: `1px solid ${theme.border}`, background: "#fff", position: "sticky", top: 0, fontWeight: 600, color: theme.text, whiteSpace: "nowrap" }}>{c}</th>
                ))}
                {!isView && <th style={{ borderBottom: `1px solid ${theme.border}`, background: "#fff", position: "sticky", top: 0 }}></th>}
              </tr>
            </thead>
            <tbody>
              {draft && (
                <tr style={{ background: "#eff6ff" }}>
                  <td style={{ textAlign: "right", color: theme.muted, padding: "3px 8px", borderBottom: `1px solid ${theme.border}` }}>＋</td>
                  {data.columns.map(c => (
                    <td key={c} style={{ padding: 2, borderBottom: `1px solid ${theme.border}`, maxWidth: 300 }}>
                      <input
                        autoFocus={c === data.columns[0]}
                        value={draft[c] ?? ""}
                        onChange={e => setDraft(d => d ? { ...d, [c]: e.target.value } : d)}
                        style={{
                          width: "100%", boxSizing: "border-box", fontSize: 11, fontFamily: "monospace",
                          padding: "3px 6px", border: `1px solid ${theme.accent}`, borderRadius: 4, outline: "none", background: "#fff",
                        }}
                      />
                    </td>
                  ))}
                  <td style={{ padding: 2, borderBottom: `1px solid ${theme.border}` }}>
                    <div style={{ display: "flex", gap: 4 }}>
                      <button onClick={saveDraft} disabled={saving === -1}
                        style={{ width: 22, height: 22, borderRadius: 4, border: "none", background: theme.ok, color: "#fff", cursor: "pointer", fontSize: 12 }}
                        title="Salvar linha">✓</button>
                      <button onClick={cancelDraft}
                        style={{ width: 22, height: 22, borderRadius: 4, border: "none", background: "#fee2e2", color: theme.danger, cursor: "pointer", fontSize: 12 }}
                        title="Cancelar">✕</button>
                    </div>
                  </td>
                </tr>
              )}
              {data.rows.map((row, i) => (
                <tr key={i} style={{ background: i % 2 ? "#fafbfd" : "#fff" }}>
                  <td style={{ textAlign: "right", color: theme.muted, padding: "3px 8px", borderBottom: `1px solid ${theme.border}` }}>{i + 1 + offset}</td>
                  {data.columns.map(c => {
                    return (
                      <td key={c} style={{ padding: 2, borderBottom: `1px solid ${theme.border}`, maxWidth: 300 }}>
                        {isView ? (
                          <span style={{ padding: "2px 6px", fontFamily: "monospace", fontSize: 11 }}>
                            {row[c] === null || row[c] === undefined ? <span style={{ color: theme.muted, fontStyle: "italic" }}>NULL</span> : String(row[c])}
                          </span>
                        ) : (
                          <input
                            defaultValue={row[c] === null || row[c] === undefined ? "" : String(row[c])}
                            onFocus={() => setEditing(e => ({ ...e, [i]: { ...e[i], [c]: row[c] } }))}
                            onChange={e => setEditing(st => ({ ...st, [i]: { ...st[i], [c]: e.target.value } }))}
                            onBlur={() => saveCell(i, c, editing[i]?.[c] ?? row[c])}
                            style={{
                              width: "100%", boxSizing: "border-box", fontSize: 11, fontFamily: "monospace",
                              padding: "3px 6px", border: `1px solid transparent`, borderRadius: 4, outline: "none", background: "transparent",
                            }}
                            onMouseEnter={e => { (e.target as HTMLInputElement).style.background = "#fff"; (e.target as HTMLInputElement).style.borderColor = theme.borderStrong; }}
                            onMouseLeave={e => { (e.target as HTMLInputElement).style.background = "transparent"; (e.target as HTMLInputElement).style.borderColor = "transparent"; }}
                          />
                        )}
                      </td>
                    );
                  })}
                  {!isView && (
                    <td style={{ padding: "2px 8px", borderBottom: `1px solid ${theme.border}` }}>
                      <button onClick={() => deleteRow(i)} disabled={saving === i}
                              style={{ background: "none", border: "none", cursor: "pointer", color: theme.danger, fontSize: 12 }}>
                        🗑
                      </button>
                    </td>
                  )}
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
    </div>
  );
}
