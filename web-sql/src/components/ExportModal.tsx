import { useState } from "react";
import { apiExportDownload, apiExportText } from "../api";
import type { ExportFormat } from "../api";
import { theme, Btn, ErrorBanner } from "../ui";

export interface ExportModalProps {
  columns: string[];
  allRows: Record<string, unknown>[];
  selectedRows: Record<string, unknown>[];
  dbType?: string;
  schema?: string;
  table?: string;
  onClose: () => void;
}

const FORMATS: { id: ExportFormat; label: string; desc: string }[] = [
  { id: "csv", label: "CSV", desc: "Valores separados por delimitador (Excel / Calc)" },
  { id: "tsv", label: "TSV", desc: "Separado por tabulação" },
  { id: "json", label: "JSON", desc: "Array estruturado formatado" },
  { id: "sql", label: "SQL INSERT", desc: "Instruções INSERT INTO prontas para executar" },
  { id: "markdown", label: "Markdown", desc: "Tabela GFM para documentação" },
  { id: "html", label: "HTML", desc: "Tabela HTML independente" },
  { id: "xml", label: "XML", desc: "Documento XML <rows><row>" },
];

export function ExportModal(props: ExportModalProps) {
  const { columns, allRows, selectedRows, dbType, schema, table, onClose } = props;
  const [format, setFormat] = useState<ExportFormat>("csv");
  const [delimiter, setDelimiter] = useState(",");
  const [includeHeader, setIncludeHeader] = useState(true);
  const [scope, setScope] = useState<"all" | "selected">(selectedRows.length > 0 ? "selected" : "all");
  const [busy, setBusy] = useState(false);
  const [copied, setCopied] = useState(false);
  const [err, setErr] = useState<string | null>(null);

  const targetRows = scope === "selected" && selectedRows.length > 0 ? selectedRows : allRows;

  const opts = () => ({
    format,
    labels: columns,
    rows: targetRows,
    delimiter,
    includeHeader,
    dbType,
    schema,
    table,
  });

  const handleDownload = async () => {
    setBusy(true); setErr(null);
    try {
      await apiExportDownload(opts());
      onClose();
    } catch (e: any) {
      setErr(e.message);
    }
    setBusy(false);
  };

  const handleCopy = async () => {
    setBusy(true); setErr(null);
    try {
      const txt = await apiExportText(opts());
      await navigator.clipboard.writeText(txt);
      setCopied(true);
      setTimeout(() => setCopied(false), 1500);
    } catch (e: any) {
      setErr(e.message);
    }
    setBusy(false);
  };

  return (
    <div
      onClick={onClose}
      style={{
        position: "fixed", inset: 0, background: "rgba(15,23,42,0.45)",
        display: "flex", alignItems: "center", justifyContent: "center", zIndex: 1200,
      }}
    >
      <div
        onClick={e => e.stopPropagation()}
        style={{
          background: "#fff", borderRadius: 12, width: 520, maxWidth: "94vw",
          boxShadow: "0 20px 50px rgba(15,23,42,0.25)", overflow: "hidden",
        }}
      >
        <div style={{
          display: "flex", alignItems: "center", padding: "12px 16px",
          borderBottom: `1px solid ${theme.border}`, background: "#f8fafc",
        }}>
          <div style={{ fontWeight: 700, fontSize: 14, flex: 1 }}>Exportar Dados</div>
          <button onClick={onClose} style={{ border: "none", background: "none", cursor: "pointer", fontSize: 15, color: theme.muted }}>✕</button>
        </div>

        <div style={{ padding: 16, display: "flex", flexDirection: "column", gap: 14 }}>
          <div>
            <div style={{ fontSize: 12, fontWeight: 600, color: theme.muted, marginBottom: 6 }}>Formato</div>
            <div style={{ display: "grid", gridTemplateColumns: "1fr 1fr", gap: 6 }}>
              {FORMATS.map(f => (
                <button
                  key={f.id}
                  onClick={() => setFormat(f.id)}
                  style={{
                    textAlign: "left", padding: "8px 10px", borderRadius: 6, cursor: "pointer",
                    border: `1px solid ${format === f.id ? theme.accent : theme.border}`,
                    background: format === f.id ? "#eff6ff" : "#fff",
                  }}
                >
                  <div style={{ fontWeight: 700, fontSize: 12, color: format === f.id ? theme.accent : theme.text }}>{f.label}</div>
                  <div style={{ fontSize: 11, color: theme.muted }}>{f.desc}</div>
                </button>
              ))}
            </div>
          </div>

          <div style={{ display: "flex", gap: 16, alignItems: "center", flexWrap: "wrap", fontSize: 12 }}>
            <label style={{ display: "flex", alignItems: "center", gap: 6 }}>
              <input type="radio" checked={scope === "all"} onChange={() => setScope("all")} />
              Todas carregadas ({allRows.length})
            </label>
            <label style={{ display: "flex", alignItems: "center", gap: 6, opacity: selectedRows.length ? 1 : 0.5 }}>
              <input
                type="radio"
                disabled={selectedRows.length === 0}
                checked={scope === "selected"}
                onChange={() => setScope("selected")}
              />
              Linhas selecionadas ({selectedRows.length})
            </label>
          </div>

          {(format === "csv" || format === "tsv") && (
            <div style={{ display: "flex", gap: 16, alignItems: "center", fontSize: 12 }}>
              {format === "csv" && (
                <label style={{ display: "flex", alignItems: "center", gap: 6 }}>
                  Delimitador:
                  <select
                    value={delimiter}
                    onChange={e => setDelimiter(e.target.value)}
                    style={{ fontSize: 12, padding: "4px 8px", borderRadius: 4, border: `1px solid ${theme.borderStrong}` }}
                  >
                    <option value=",">Vírgula (,)</option>
                    <option value=";">Ponto e vírgula (;)</option>
                    <option value="\t">Tabulação (\t)</option>
                    <option value="|">Pipe (|)</option>
                  </select>
                </label>
              )}
              <label style={{ display: "flex", alignItems: "center", gap: 6 }}>
                <input type="checkbox" checked={includeHeader} onChange={e => setIncludeHeader(e.target.checked)} />
                Incluir cabeçalho
              </label>
            </div>
          )}

          <ErrorBanner msg={err} />
        </div>

        <div style={{
          display: "flex", justifyContent: "flex-end", gap: 8, padding: "10px 16px",
          borderTop: `1px solid ${theme.border}`, background: "#f8fafc",
        }}>
          <Btn variant="ghost" onClick={onClose}>Cancelar</Btn>
          <Btn variant="soft" disabled={busy || targetRows.length === 0} onClick={handleCopy}>
            {copied ? "Copiado ✓" : "Copiar para área de transferência"}
          </Btn>
          <Btn disabled={busy || targetRows.length === 0} onClick={handleDownload}>
            {busy ? "Exportando…" : "Baixar arquivo"}
          </Btn>
        </div>
      </div>
    </div>
  );
}
