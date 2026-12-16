import { useEffect, useMemo, useRef, useState } from "react";
import { theme } from "../ui";

export interface ValuePanelProps {
  column: string | null;
  columnType?: string;
  value: unknown;
  editable: boolean;
  onApply?: (newValue: unknown) => void;
  onClose: () => void;
}

type FormatTab = "text" | "json" | "xml" | "hex";

function toHexDump(str: string): string {
  const bytes = new TextEncoder().encode(str);
  const lines: string[] = [];
  for (let i = 0; i < Math.min(bytes.length, 4096); i += 16) {
    const slice = bytes.slice(i, i + 16);
    const offset = i.toString(16).padStart(6, "0");
    const hex = Array.from(slice).map(b => b.toString(16).padStart(2, "0")).join(" ").padEnd(47, " ");
    const ascii = Array.from(slice).map(b => (b >= 32 && b <= 126 ? String.fromCharCode(b) : ".")).join("");
    lines.push(`${offset}  ${hex}  ${ascii}`);
  }
  if (bytes.length > 4096) lines.push(`... (${bytes.length - 4096} bytes omitidos)`);
  return lines.join("\n");
}

function prettyXml(xml: string): string {
  let formatted = "";
  let indent = 0;
  const tokens = xml.replace(/>\s*</g, ">\n<").split("\n");
  for (const raw of tokens) {
    const t = raw.trim();
    if (!t) continue;
    if (t.startsWith("</")) indent = Math.max(0, indent - 1);
    formatted += "  ".repeat(indent) + t + "\n";
    if (t.startsWith("<") && !t.startsWith("</") && !t.endsWith("/>") && !t.startsWith("<?") && !t.includes("</")) {
      indent++;
    }
  }
  return formatted.trim();
}

export function ValuePanel(props: ValuePanelProps) {
  const { column, columnType, value, editable, onApply, onClose } = props;
  const isNull = value === null || value === undefined;
  const rawStr = isNull ? "" : String(value);

  const [tab, setTab] = useState<FormatTab>("text");
  const [draft, setDraft] = useState<string>(rawStr);
  const [dirty, setDirty] = useState(false);
  const [copied, setCopied] = useState(false);
  const fileRef = useRef<HTMLInputElement>(null);

  useEffect(() => {
    setDraft(isNull ? "" : String(value));
    setDirty(false);
    // Auto-select JSON tab if value looks like JSON
    const s = isNull ? "" : String(value).trim();
    if ((s.startsWith("{") && s.endsWith("}")) || (s.startsWith("[") && s.endsWith("]"))) {
      try { JSON.parse(s); setTab("json"); return; } catch { /* ignore */ }
    }
    if (s.startsWith("<") && s.endsWith(">")) {
      setTab("xml");
    } else if (s.startsWith("base64:")) {
      setTab("hex");
    } else {
      setTab("text");
    }
  }, [column, value, isNull]);

  const jsonState = useMemo(() => {
    if (!draft.trim()) return { ok: true, pretty: "" };
    try {
      const parsed = JSON.parse(draft);
      return { ok: true, pretty: JSON.stringify(parsed, null, 2) };
    } catch (e: any) {
      return { ok: false, error: e.message, pretty: draft };
    }
  }, [draft]);

  const byteLen = useMemo(() => new TextEncoder().encode(draft).length, [draft]);

  const copy = () => {
    navigator.clipboard?.writeText(isNull && !dirty ? "NULL" : draft);
    setCopied(true);
    setTimeout(() => setCopied(false), 1200);
  };

  const downloadValue = () => {
    const ext = tab === "json" ? "json" : tab === "xml" ? "xml" : "txt";
    const blob = new Blob([draft], { type: "text/plain;charset=utf-8" });
    const url = URL.createObjectURL(blob);
    const a = document.createElement("a");
    a.href = url;
    a.download = `${column || "valor"}.${ext}`;
    a.click();
    setTimeout(() => URL.revokeObjectURL(url), 3000);
  };

  const loadFromFile = (e: React.ChangeEvent<HTMLInputElement>) => {
    const file = e.target.files?.[0];
    if (!file) return;
    file.text().then(txt => {
      setDraft(txt);
      setDirty(true);
    });
    e.target.value = "";
  };

  if (!column) {
    return (
      <div style={panelShell}>
        <div style={panelHeader}>
          <span>Painel de Valor</span>
          <button onClick={onClose} style={iconBtn}>✕</button>
        </div>
        <div style={{ padding: 16, color: theme.muted, fontSize: 12 }}>
          Selecione uma célula na grade para inspecionar ou editar o valor completo.
        </div>
      </div>
    );
  }

  return (
    <div style={panelShell}>
      <div style={panelHeader}>
        <div style={{ minWidth: 0, flex: 1 }}>
          <div style={{ fontWeight: 700, fontSize: 12, overflow: "hidden", textOverflow: "ellipsis", whiteSpace: "nowrap" }}>
            {column}
          </div>
          {columnType && <div style={{ fontSize: 10, color: theme.muted, fontFamily: "monospace" }}>{columnType}</div>}
        </div>
        <button onClick={onClose} style={iconBtn} title="Fechar painel">✕</button>
      </div>

      {/* Format tabs */}
      <div style={{ display: "flex", borderBottom: `1px solid ${theme.border}`, background: "#f5f5f7", padding: "0 6px", gap: 2 }}>
        {(["text", "json", "xml", "hex"] as FormatTab[]).map(t => (
          <button
            key={t}
            onClick={() => setTab(t)}
            style={{
              border: "none", background: "none", cursor: "pointer", padding: "6px 8px",
              fontSize: 11, fontWeight: tab === t ? 700 : 500,
              color: tab === t ? theme.accent : theme.muted,
              borderBottom: tab === t ? `2px solid ${theme.accent}` : "2px solid transparent",
              textTransform: "uppercase",
            }}
          >
            {t}
          </button>
        ))}
      </div>

      {/* Content */}
      <div style={{ flex: 1, display: "flex", flexDirection: "column", minHeight: 0, padding: 8, gap: 6 }}>
        {tab === "hex" ? (
          <pre style={{
            flex: 1, margin: 0, padding: 8, overflow: "auto", background: "#1d1d1f", color: "#e5e5ea",
            borderRadius: 6, fontSize: 11, fontFamily: "ui-monospace, Menlo, Consolas, monospace", lineHeight: 1.45,
          }}>
            {isNull && !dirty ? "NULL" : toHexDump(draft)}
          </pre>
        ) : (
          <>
            {tab === "json" && !jsonState.ok && (
              <div style={{ fontSize: 11, color: theme.danger, background: theme.dangerSoft, padding: "4px 8px", borderRadius: 4 }}>
                JSON inválido: {jsonState.error}
              </div>
            )}
            <textarea
              value={isNull && !dirty ? "" : draft}
              placeholder={isNull && !dirty ? "NULL" : ""}
              readOnly={!editable}
              spellCheck={false}
              onChange={e => { setDraft(e.target.value); setDirty(true); }}
              style={{
                flex: 1, resize: "none", border: `1px solid ${theme.borderStrong}`, borderRadius: 6,
                padding: 8, fontFamily: "ui-monospace, Menlo, Consolas, monospace", fontSize: 12,
                lineHeight: 1.45, outline: "none", background: editable ? "#fff" : "#f5f5f7", color: theme.text,
              }}
            />
          </>
        )}

        {/* Format helpers */}
        <div style={{ display: "flex", alignItems: "center", gap: 6, flexWrap: "wrap", fontSize: 11, color: theme.muted }}>
          <span>{isNull && !dirty ? "NULL" : `${draft.length} chars · ${byteLen} bytes`}</span>
          <div style={{ flex: 1 }} />
          {tab === "json" && jsonState.ok && draft.trim() && (
            <button onClick={() => { setDraft(jsonState.pretty); setDirty(true); }} style={miniBtn}>
              Formatar JSON
            </button>
          )}
          {tab === "xml" && draft.trim() && (
            <button onClick={() => { setDraft(prettyXml(draft)); setDirty(true); }} style={miniBtn}>
              Formatar XML
            </button>
          )}
        </div>
      </div>

      {/* Footer actions */}
      <div style={{
        display: "flex", gap: 6, flexWrap: "wrap", padding: "8px 10px",
        borderTop: `1px solid ${theme.border}`, background: "#f5f5f7",
      }}>
        <button onClick={copy} style={miniBtn}>{copied ? "Copiado ✓" : "Copiar"}</button>
        <button onClick={downloadValue} style={miniBtn}>Baixar</button>
        {editable && (
          <>
            <button onClick={() => fileRef.current?.click()} style={miniBtn}>Carregar…</button>
            <input ref={fileRef} type="file" style={{ display: "none" }} onChange={loadFromFile} />
            <button
              onClick={() => { onApply?.(null); setDirty(false); }}
              style={{ ...miniBtn, color: theme.warn }}
              title="Definir célula como NULL"
            >
              NULL
            </button>
            <button
              onClick={() => { onApply?.(draft); setDirty(false); }}
              disabled={!dirty}
              style={{
                ...miniBtn,
                marginLeft: "auto",
                background: dirty ? theme.accent : "#e5e5ea",
                color: dirty ? "#fff" : theme.muted,
                borderColor: "transparent",
                fontWeight: 600,
              }}
            >
              Aplicar
            </button>
          </>
        )}
      </div>
    </div>
  );
}

const panelShell: React.CSSProperties = {
  width: 320, minWidth: 260, maxWidth: 420, background: "#fff",
  borderLeft: `1px solid ${theme.border}`, display: "flex", flexDirection: "column",
  minHeight: 0, overflow: "hidden",
};

const panelHeader: React.CSSProperties = {
  display: "flex", alignItems: "center", gap: 8, padding: "8px 10px",
  borderBottom: `1px solid ${theme.border}`, background: "#f5f5f7", fontWeight: 700, fontSize: 12,
  flexShrink: 0,
};

const iconBtn: React.CSSProperties = {
  border: "none", background: "none", cursor: "pointer", color: theme.muted, fontSize: 13, padding: "2px 6px",
};

const miniBtn: React.CSSProperties = {
  fontSize: 11, padding: "4px 8px", borderRadius: 4, border: `1px solid ${theme.borderStrong}`,
  background: "#fff", color: theme.text, cursor: "pointer",
};
