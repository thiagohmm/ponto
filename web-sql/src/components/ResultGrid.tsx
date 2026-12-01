import type { QueryResult } from "../api";
import { theme, Badge } from "../ui";

/** Renders one result set (or update count) from /api/execute. */
export function ResultGrid(props: { result: QueryResult; collapsible?: boolean }) {
  const r = props.result;
  if (r.type === "update") {
    return (
      <div style={{ padding: "8px 16px", background: "#fff", borderBottom: `1px solid ${theme.border}` }}>
        <Badge>UPDATE</Badge>
        <span style={{ marginLeft: 8, color: theme.muted, fontSize: 12, fontFamily: "monospace" }}>
          {r.updateCount} linha(s) afetada(s) · {r.sql.slice(0, 80)}
        </span>
      </div>
    );
  }
  const rows = r.rows ?? [];
  const labels = r.labels ?? [];
  if (rows.length === 0) {
    return <div style={{ padding: "8px 16px", color: theme.muted, fontSize: 12, background: "#fff" }}>(sem linhas)</div>;
  }
  return (
    <div style={{ overflow: "auto" }}>
      <div style={{ padding: "6px 16px", fontSize: 11, color: theme.muted, background: "#f8fafc", borderBottom: `1px solid ${theme.border}`, display: "flex", gap: 8, alignItems: "center" }}>
        <Badge>SELECT</Badge>
        {r.rowCount} linha(s){r.truncated ? " (limitado)" : ""}
      </div>
      <table style={{ borderCollapse: "collapse", width: "100%", fontSize: 12, fontFamily: "monospace" }}>
        <thead>
          <tr>
            <th style={{ textAlign: "right", color: theme.muted, padding: "4px 8px", fontWeight: 500, borderBottom: `1px solid ${theme.border}`, background: "#fff", position: "sticky", top: 0 }}>#</th>
            {labels.map(l => (
              <th key={l} style={{ textAlign: "left", padding: "4px 10px", fontWeight: 600, borderBottom: `1px solid ${theme.border}`, background: "#fff", position: "sticky", top: 0, color: theme.text, whiteSpace: "nowrap" }}>{l}</th>
            ))}
          </tr>
        </thead>
        <tbody>
          {rows.map((row, i) => (
            <tr key={i} style={{ background: i % 2 ? "#fafbfd" : "#fff" }}>
              <td style={{ textAlign: "right", color: theme.muted, padding: "3px 8px", borderBottom: `1px solid ${theme.border}` }}>{i + 1}</td>
              {labels.map(l => (
                <td key={l} style={{ padding: "3px 10px", borderBottom: `1px solid ${theme.border}`, color: theme.text, whiteSpace: "nowrap", maxWidth: 400, overflow: "hidden", textOverflow: "ellipsis" }} title={String(row[l] ?? "")}>
                  {row[l] === null || row[l] === undefined
                    ? <span style={{ color: theme.muted, fontStyle: "italic" }}>NULL</span>
                    : String(row[l])}
                </td>
              ))}
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  );
}
