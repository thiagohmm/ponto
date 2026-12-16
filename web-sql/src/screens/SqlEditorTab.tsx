import { useCallback, useEffect, useRef, useState } from "react";
import { apiExecute, apiExplain } from "../api";
import type { ExplainResponse, QueryResult } from "../api";
import { theme, Badge, ErrorBanner } from "../ui";
import { DataViewer } from "../components/DataViewer";
import { extractStatementAtCursor, formatSql } from "../utils/sqlFormat";
import { SqlAutocomplete, clearCompletionCache, fetchCompletion } from "../components/SqlAutocomplete";
import type { PopupPosition } from "../components/SqlAutocomplete";
import { detectContext, mergeSuggestions, tableHint } from "../utils/sqlCompletion";
import type { Suggestion } from "../utils/sqlCompletion";
import { getCaretCoordinates } from "../utils/caretCoordinates";

/** Delay (ms) before suggestions appear while typing. */
const AC_DEBOUNCE_MS = 150;
/** Minimum typed characters before the automatic trigger fires. */
const AC_MIN_CHARS = 1;

export interface SqlEditorTabProps {
  connId: string;
  dbType?: string;
  initialSql?: string;
}

interface HistoryItem {
  id: string;
  sql: string;
  elapsedMs: number;
  at: string;
  rows?: number;
}

const HISTORY_KEY = "ponto_sql_history_v1";

function loadHistory(): HistoryItem[] {
  try {
    const raw = localStorage.getItem(HISTORY_KEY);
    return raw ? JSON.parse(raw) : [];
  } catch {
    return [];
  }
}

function saveHistory(items: HistoryItem[]) {
  try {
    localStorage.setItem(HISTORY_KEY, JSON.stringify(items.slice(0, 50)));
  } catch { /* ignore */ }
}

const SNIPPETS = [
  { label: "SELECT básico", sql: "SELECT *\nFROM tabela\nWHERE 1 = 1\nLIMIT 100;" },
  { label: "GROUP BY + COUNT", sql: "SELECT coluna, COUNT(*) AS total\nFROM tabela\nGROUP BY coluna\nORDER BY total DESC\nLIMIT 50;" },
  { label: "INNER JOIN", sql: "SELECT a.*, b.*\nFROM tabela_a a\nINNER JOIN tabela_b b ON b.a_id = a.id\nLIMIT 100;" },
  { label: "CTE (WITH)", sql: "WITH base AS (\n  SELECT *\n  FROM tabela\n)\nSELECT *\nFROM base\nLIMIT 100;" },
];

export function SqlEditorTab(props: SqlEditorTabProps) {
  const { connId, dbType, initialSql = "SELECT 1;" } = props;
  const [sql, setSql] = useState(initialSql);
  const [maxRows, setMaxRows] = useState(500);
  const [running, setRunning] = useState(false);
  const [execErr, setExecErr] = useState<string | null>(null);
  const [elapsed, setElapsed] = useState<number | null>(null);
  const [results, setResults] = useState<QueryResult[]>([]);
  const [explainRes, setExplainRes] = useState<ExplainResponse | null>(null);
  const [activeResultTab, setActiveResultTab] = useState<number | "log" | "explain">(0);
  const [showHistory, setShowHistory] = useState(false);
  const [history, setHistory] = useState<HistoryItem[]>(() => loadHistory());
  const [editorHeightPct, setEditorHeightPct] = useState(42);
  const taRef = useRef<HTMLTextAreaElement>(null);
  const containerRef = useRef<HTMLDivElement>(null);

  // —— Autocomplete ——
  const [acItems, setAcItems] = useState<Suggestion[]>([]);
  const [acIndex, setAcIndex] = useState(0);
  const [acPos, setAcPos] = useState<PopupPosition | null>(null);
  const [acRange, setAcRange] = useState<{ from: number; to: number } | null>(null);
  const acTimer = useRef<number | null>(null);
  const acOpen = acPos !== null && acItems.length > 0;
  const gutterRef = useRef<HTMLDivElement>(null);

  /** Mantém a numeração de linhas alinhada com o scroll do textarea. */
  const syncGutterScroll = () => {
    const ta = taRef.current;
    const g = gutterRef.current;
    if (ta && g) g.scrollTop = ta.scrollTop;
  };

  useEffect(() => {
    setSql(initialSql);
  }, [initialSql]);

  const lineCount = sql.split("\n").length;

  // Re-sincroniza a numeração após mudanças de conteúdo/altura do editor.
  useEffect(() => {
    const ta = taRef.current;
    const g = gutterRef.current;
    if (ta && g) g.scrollTop = ta.scrollTop;
  }, [sql, lineCount, editorHeightPct]);

  // —— Autocomplete ————————————————————————————————————————————————————————————
  const acReq = useRef(0);

  const closeAutocomplete = useCallback(() => {
    if (acTimer.current !== null) { window.clearTimeout(acTimer.current); acTimer.current = null; }
    acReq.current++;
    setAcPos(null);
    setAcItems([]);
    setAcIndex(0);
    setAcRange(null);
  }, []);

  /** Recomputes the suggestions for the caret. `explicit` = Ctrl+Space (works with no prefix). */
  const refreshAutocomplete = useCallback(async (explicit: boolean) => {
    const ta = taRef.current;
    if (!ta) return;
    const cursor = ta.selectionStart ?? sql.length;
    const ctx = detectContext(sql, cursor);
    if (!explicit && ctx.prefix.length < AC_MIN_CHARS) { closeAutocomplete(); return; }

    const myReq = ++acReq.current;

    // `schema.` / `table.` beats the generic "last FROM/JOIN/UPDATE" hint.
    let schema: string | null = null;
    let table: string | null = null;
    if (ctx.qualifier) {
      const parts = ctx.qualifier.split(".");
      if (parts.length > 1) { schema = parts[0]; table = parts[parts.length - 1]; }
      else table = parts[0];
    }
    if (!table) {
      const hint = tableHint(sql, cursor);
      table = hint?.table ?? null;
      schema = hint?.schema ?? null;
    }

    let items: Suggestion[];
    try {
      const meta = await fetchCompletion({ connectionId: connId, prefix: ctx.prefix, table, schema });
      items = mergeSuggestions(ctx, meta.tables, meta.columns, dbType);
    } catch {
      // Connection offline or metadata unavailable: keywords still help.
      items = mergeSuggestions(ctx, [], [], dbType);
    }
    if (myReq !== acReq.current) return;
    if (items.length === 0) { closeAutocomplete(); return; }

    const caret = getCaretCoordinates(ta, cursor);
    if (!caret) return;
    const popupHeight = Math.min(260, items.length * 27 + 26);
    const roomBelow = window.innerHeight - (caret.top + caret.lineHeight);
    const above = roomBelow < popupHeight && caret.top > popupHeight;
    setAcItems(items);
    setAcIndex(0);
    setAcRange({ from: ctx.replaceFrom, to: ctx.replaceTo });
    setAcPos({ top: above ? caret.top : caret.top + caret.lineHeight, left: caret.left, above });
  }, [connId, dbType, sql, closeAutocomplete]);

  /** Debounced trigger while typing. */
  const scheduleAutocomplete = useCallback(() => {
    if (acTimer.current !== null) window.clearTimeout(acTimer.current);
    acTimer.current = window.setTimeout(() => { void refreshAutocomplete(false); }, AC_DEBOUNCE_MS);
  }, [refreshAutocomplete]);

  /** Replaces the word under the caret with the chosen suggestion. */
  const acceptSuggestion = useCallback((item: Suggestion) => {
    const ta = taRef.current;
    if (!ta || !acRange) { closeAutocomplete(); return; }
    const next = sql.slice(0, acRange.from) + item.label + sql.slice(acRange.to);
    const caret = acRange.from + item.label.length;
    setSql(next);
    closeAutocomplete();
    requestAnimationFrame(() => {
      const el = taRef.current;
      if (!el) return;
      el.focus();
      el.setSelectionRange(caret, caret);
    });
  }, [sql, acRange, closeAutocomplete]);

  /** Descarta o timer pendente quando a aba é fechada. */
  useEffect(() => () => {
    if (acTimer.current !== null) window.clearTimeout(acTimer.current);
  }, []);

  const executeSql = async (mode: "statement" | "script") => {
    closeAutocomplete();
    if (!connId) { setExecErr("Selecione uma conexão."); return; }
    let toRun = sql;
    const ta = taRef.current;
    if (ta && ta.selectionStart !== ta.selectionEnd) {
      toRun = sql.slice(ta.selectionStart, ta.selectionEnd);
    } else if (mode === "statement" && ta) {
      toRun = extractStatementAtCursor(sql, ta.selectionStart);
    }
    if (!toRun.trim()) { setExecErr("SQL vazio."); return; }

    setRunning(true); setExecErr(null); setExplainRes(null);
    try {
      const res = await apiExecute(connId, toRun, maxRows);
      setResults(res.results);
      setElapsed(res.elapsedMs);
      const firstSelect = res.results.findIndex(r => r.type === "select");
      setActiveResultTab(firstSelect >= 0 ? firstSelect : "log");

      const item: HistoryItem = {
        id: `${Date.now()}`,
        sql: toRun.trim(),
        elapsedMs: res.elapsedMs,
        at: new Date().toLocaleTimeString(),
        rows: res.results[firstSelect]?.rowCount,
      };
      setHistory(prev => {
        const next = [item, ...prev.filter(x => x.sql !== item.sql)].slice(0, 50);
        saveHistory(next);
        return next;
      });
    } catch (e: any) {
      setExecErr(e.message);
    }
    setRunning(false);
  };

  const runExplain = async () => {
    if (!connId) return;
    const ta = taRef.current;
    let toRun = sql;
    if (ta && ta.selectionStart !== ta.selectionEnd) {
      toRun = sql.slice(ta.selectionStart, ta.selectionEnd);
    } else if (ta) {
      toRun = extractStatementAtCursor(sql, ta.selectionStart);
    }
    if (!toRun.trim()) return;
    setRunning(true); setExecErr(null);
    try {
      const res = await apiExplain(connId, toRun);
      setExplainRes(res);
      setElapsed(res.elapsedMs);
      setActiveResultTab("explain");
    } catch (e: any) {
      setExecErr(e.message);
    }
    setRunning(false);
  };

  const startResize = (e: React.MouseEvent) => {
    e.preventDefault();
    const startY = e.clientY;
    const startPct = editorHeightPct;
    const boxH = containerRef.current?.clientHeight ?? 600;
    const onMove = (ev: MouseEvent) => {
      const deltaPct = ((ev.clientY - startY) / boxH) * 100;
      setEditorHeightPct(Math.max(18, Math.min(78, startPct + deltaPct)));
    };
    const onUp = () => {
      window.removeEventListener("mousemove", onMove);
      window.removeEventListener("mouseup", onUp);
    };
    window.addEventListener("mousemove", onMove);
    window.addEventListener("mouseup", onUp);
  };

  return (
    <div ref={containerRef} className="ds-pane" style={{ height: "100%", background: "#fff" }}>
      {/* SQL Editor Toolbar (CloudBeaver SQL Editor style) */}
      <div style={{
        display: "flex", alignItems: "center", gap: 6, padding: "6px 10px",
        borderBottom: `1px solid ${theme.border}`, background: "#ffffff", flexWrap: "wrap",
        flexShrink: 0,
      }}>
        <button
          onClick={() => executeSql("statement")}
          disabled={running}
          style={toolBtnPrimary}
          title="Executar seleção ou instrução atual (Ctrl/Cmd+Enter)"
        >
          {running ? "Executando…" : "▸ Executar"}
        </button>
        <button
          onClick={() => executeSql("script")}
          disabled={running}
          style={toolBtn}
          title="Executar todo o script (Ctrl/Cmd+Shift+Enter)"
        >
          ▸▸ Script
        </button>
        <button
          onClick={runExplain}
          disabled={running}
          style={toolBtn}
          title="Plano de execução (EXPLAIN)"
        >
          ⚡ Explicar
        </button>
        <button
          onClick={() => setSql(s => formatSql(s))}
          style={toolBtn}
          title="Formatar SQL"
        >
          ✦ Formatar
        </button>
        <button
          onClick={() => {
            clearCompletionCache();
            if (acTimer.current !== null) window.clearTimeout(acTimer.current);
            void refreshAutocomplete(true);
          }}
          style={toolBtn}
          title="Recarrega tabelas/colunas do cache e reabre as sugestões (Ctrl+Space)"
        >
          ⟳ Objetos
        </button>

        <select
          defaultValue=""
          onChange={e => {
            if (!e.target.value) return;
            const snip = SNIPPETS[Number(e.target.value)];
            if (snip) { setSql(prev => (prev.trim() ? `${prev.trim()}\n\n${snip.sql}` : snip.sql)); closeAutocomplete(); }
            e.target.value = "";
          }}
          style={selectTool}
          title="Inserir template SQL"
        >
          <option value="">Snippets…</option>
          {SNIPPETS.map((s, i) => <option key={s.label} value={i}>{s.label}</option>)}
        </select>

        <div style={{ flex: 1 }} />

        <label style={{ display: "inline-flex", alignItems: "center", gap: 4, fontSize: 11, color: theme.muted }}>
          Limite:
          <select value={maxRows} onChange={e => setMaxRows(Number(e.target.value))} style={selectTool}>
            {[100, 200, 500, 1000, 2000, 5000].map(n => <option key={n} value={n}>{n} linhas</option>)}
          </select>
        </label>

        <button
          onClick={() => setShowHistory(h => !h)}
          style={showHistory ? toolBtnActive : toolBtn}
          title="Histórico de consultas executadas"
        >
          🕒 Histórico ({history.length})
        </button>
      </div>

      {/* Editor + Optional History Drawer */}
      <div className="ds-pane" style={{ height: `${editorHeightPct}%`, minHeight: 110, flexDirection: "row", background: "#1d1d1f" }}>
        {/* Line numbers gutter (rolagem sincronizada com o textarea) */}
        <div
          ref={gutterRef}
          style={{
            width: 42, padding: "12px 6px", textAlign: "right", color: "#6e6e73",
            fontFamily: "ui-monospace, Menlo, Consolas, monospace", fontSize: 13, lineHeight: 1.55,
            background: "#161617", borderRight: "1px solid #2c2c2e", userSelect: "none",
            overflow: "hidden", flexShrink: 0, boxSizing: "border-box",
          }}
        >
          {Array.from({ length: lineCount }, (_, i) => <div key={i}>{i + 1}</div>)}
        </div>

        <textarea
          ref={taRef}
          value={sql}
          onChange={e => { setSql(e.target.value); scheduleAutocomplete(); }}
          spellCheck={false}
          onScroll={() => { syncGutterScroll(); closeAutocomplete(); }}
          onBlur={() => closeAutocomplete()}
          onKeyDown={e => {
            // Popup aberto: navegação e aceitação primeiro.
            if (acOpen) {
              if (e.key === "ArrowDown") { e.preventDefault(); setAcIndex(i => (i + 1) % acItems.length); return; }
              if (e.key === "ArrowUp") { e.preventDefault(); setAcIndex(i => (i - 1 + acItems.length) % acItems.length); return; }
              if (e.key === "Tab" || e.key === "Enter") {
                const item = acItems[acIndex];
                if (item) { e.preventDefault(); acceptSuggestion(item); return; }
              }
              if (e.key === "Escape") { e.preventDefault(); closeAutocomplete(); return; }
            }
            // Ctrl+Space (Ctrl+Alt+Space porque IBus/fcitx pode consumir o atalho simples).
            if (e.code === "Space" && e.ctrlKey && !e.metaKey && !e.shiftKey) {
              e.preventDefault();
              if (acTimer.current !== null) window.clearTimeout(acTimer.current);
              void refreshAutocomplete(true);
              return;
            }
            if ((e.metaKey || e.ctrlKey) && e.key === "Enter") {
              e.preventDefault();
              executeSql(e.shiftKey ? "script" : "statement");
            }
          }}
          placeholder="-- Digite SQL aqui. Ctrl/Cmd+Enter executa instrução/seleção · Ctrl/Cmd+Shift+Enter executa script completo · Ctrl+Space sugere palavras-chave, tabelas e colunas."
          style={{
            flex: 1, minWidth: 0, minHeight: 0, resize: "none", border: "none", outline: "none",
            background: theme.codeBg, color: theme.codeText,
            fontFamily: "ui-monospace, Menlo, Consolas, monospace", fontSize: 13, lineHeight: 1.55,
            padding: "12px 14px", boxSizing: "border-box",
            overflow: "auto", whiteSpace: "pre", overflowWrap: "normal", wordBreak: "normal",
          }}
        />

        {acOpen && acPos && (
          <SqlAutocomplete
            items={acItems}
            index={acIndex}
            position={acPos}
            onHover={setAcIndex}
            onPick={acceptSuggestion}
          />
        )}

        {showHistory && (
          <div
            className="ds-pane"
            style={{
              width: 300, background: "#fff", borderLeft: `1px solid ${theme.border}`,
              fontSize: 12,
            }}
          >
            <div style={{ display: "flex", alignItems: "center", padding: "6px 10px", borderBottom: `1px solid ${theme.border}`, background: "#f5f5f7", fontWeight: 700, flexShrink: 0 }}>
              <span style={{ flex: 1 }}>Histórico</span>
              {history.length > 0 && (
                <button
                  onClick={() => { setHistory([]); saveHistory([]); }}
                  style={{ border: "none", background: "none", color: theme.danger, cursor: "pointer", fontSize: 11 }}
                >
                  Limpar
                </button>
              )}
            </div>
            <div className="ds-scroll" style={{ padding: 6 }}>
              {history.length === 0 ? (
                <div style={{ color: theme.muted, padding: 10, fontSize: 11 }}>Nenhuma consulta executada ainda.</div>
              ) : history.map(h => (
                <div
                  key={h.id}
                  onClick={() => { setSql(h.sql); closeAutocomplete(); }}
                  style={{
                    padding: "6px 8px", border: `1px solid ${theme.border}`, borderRadius: 6,
                    marginBottom: 6, cursor: "pointer", background: "#f5f5f7",
                  }}
                >
                  <div style={{ fontFamily: "monospace", fontSize: 11, color: theme.text, overflow: "hidden", textOverflow: "ellipsis", whiteSpace: "nowrap" }}>
                    {h.sql}
                  </div>
                  <div style={{ fontSize: 10, color: theme.muted, marginTop: 3, display: "flex", gap: 8 }}>
                    <span>{h.at}</span>
                    <span>{h.elapsedMs} ms</span>
                    {h.rows !== undefined && <span>{h.rows} linha(s)</span>}
                  </div>
                </div>
              ))}
            </div>
          </div>
        )}
      </div>

      {/* Resizable Divider */}
      <div
        className="ds-resizer ds-resizer-h"
        onMouseDown={startResize}
        title="Arraste para redimensionar editor e resultados"
        role="separator"
        aria-orientation="horizontal"
      />

      {execErr && <div style={{ padding: "0 10px" }}><ErrorBanner msg={execErr} /></div>}

      {/* Result Tabs Bar */}
      <div style={{
        display: "flex", alignItems: "center", gap: 4, padding: "0 10px",
        borderBottom: `1px solid ${theme.border}`, background: "#f5f5f7", fontSize: 12,
        flexShrink: 0,
      }}>
        {results.map((r, i) => (
          <button
            key={i}
            onClick={() => setActiveResultTab(i)}
            style={{
              border: "none", background: "none", cursor: "pointer", padding: "7px 10px",
              fontSize: 12, fontWeight: activeResultTab === i ? 700 : 500,
              color: activeResultTab === i ? theme.accent : theme.muted,
              borderBottom: activeResultTab === i ? `2px solid ${theme.accent}` : "2px solid transparent",
            }}
          >
            {r.type === "select" ? `Resultado ${i + 1} (${r.rowCount ?? 0})` : `Comando ${i + 1}`}
          </button>
        ))}
        {explainRes && (
          <button
            onClick={() => setActiveResultTab("explain")}
            style={{
              border: "none", background: "none", cursor: "pointer", padding: "7px 10px",
              fontSize: 12, fontWeight: activeResultTab === "explain" ? 700 : 500,
              color: activeResultTab === "explain" ? theme.accent : theme.muted,
              borderBottom: activeResultTab === "explain" ? `2px solid ${theme.accent}` : "2px solid transparent",
            }}
          >
            ⚡ Plano de Execução
          </button>
        )}
        {results.length > 0 && (
          <button
            onClick={() => setActiveResultTab("log")}
            style={{
              border: "none", background: "none", cursor: "pointer", padding: "7px 10px",
              fontSize: 12, fontWeight: activeResultTab === "log" ? 700 : 500,
              color: activeResultTab === "log" ? theme.accent : theme.muted,
              borderBottom: activeResultTab === "log" ? `2px solid ${theme.accent}` : "2px solid transparent",
            }}
          >
            Saída / Log
          </button>
        )}
        <div style={{ flex: 1 }} />
        {elapsed !== null && (
          <span style={{ fontSize: 11, color: theme.muted, fontFamily: "monospace", padding: "6px 0" }}>
            {elapsed} ms · {results.length} statement{results.length === 1 ? "" : "s"}
          </span>
        )}
      </div>

      {/* Results Pane */}
      <div className="ds-pane">
        {results.length === 0 && !explainRes && !running ? (
          <div style={{ color: theme.muted, padding: 20, fontSize: 13 }}>
            Execute uma consulta (<b>Ctrl/Cmd+Enter</b>) para visualizar resultados com Grade, Registro, JSON, Gráfico, Painel de Valor, Agrupamento e Exportação.
          </div>
        ) : activeResultTab === "explain" && explainRes ? (
          <DataViewer
            columns={explainRes.labels ?? explainRes.columns ?? []}
            rows={explainRes.rows ?? []}
            executedSql={explainRes.sql}
            dbType={dbType}
          />
        ) : activeResultTab === "log" ? (
          <div className="ds-scroll" style={{ padding: 12, boxSizing: "border-box" }}>
            {results.map((r, i) => (
              <div key={i} style={{ padding: "8px 10px", border: `1px solid ${theme.border}`, borderRadius: 6, marginBottom: 8, fontSize: 12 }}>
                <div style={{ display: "flex", alignItems: "center", gap: 8, marginBottom: 4 }}>
                  <Badge color={r.type === "select" ? theme.accent : theme.ok}>{r.type.toUpperCase()}</Badge>
                  <span style={{ color: theme.muted }}>
                    {r.type === "select"
                      ? `${r.rowCount ?? 0} linha(s)${r.truncated ? " (limitado)" : ""}`
                      : `${r.updateCount ?? 0} linha(s) afetada(s)`}
                  </span>
                </div>
                <pre style={{ margin: 0, fontSize: 11, color: theme.text, whiteSpace: "pre-wrap", fontFamily: "monospace" }}>{r.sql}</pre>
              </div>
            ))}
          </div>
        ) : typeof activeResultTab === "number" && results[activeResultTab] ? (
          results[activeResultTab].type === "select" ? (
            <DataViewer
              columns={results[activeResultTab].labels ?? results[activeResultTab].columns ?? []}
              typeNames={results[activeResultTab].typeNames}
              rows={results[activeResultTab].rows ?? []}
              executedSql={results[activeResultTab].sql}
              dbType={dbType}
            />
          ) : (
            <div style={{ padding: 16 }}>
              <Badge color={theme.ok}>UPDATE</Badge>
              <span style={{ marginLeft: 8, fontSize: 13 }}>
                {results[activeResultTab].updateCount ?? 0} linha(s) afetada(s).
              </span>
              <pre style={{ marginTop: 10, padding: 10, background: "#f5f5f7", borderRadius: 6, fontSize: 12 }}>
                {results[activeResultTab].sql}
              </pre>
            </div>
          )
        ) : null}
      </div>
    </div>
  );
}

const toolBtn: React.CSSProperties = {
  fontSize: 12, padding: "5px 10px", borderRadius: 5, border: `1px solid ${theme.borderStrong}`,
  background: "#fff", color: theme.text, cursor: "pointer", fontWeight: 500,
};

const toolBtnPrimary: React.CSSProperties = {
  ...toolBtn, background: theme.accent, color: "#fff", borderColor: "transparent", fontWeight: 600,
};

const toolBtnActive: React.CSSProperties = {
  ...toolBtn, background: theme.accentSoft, color: theme.accent, borderColor: theme.accent, fontWeight: 600,
};

const selectTool: React.CSSProperties = {
  fontSize: 12, padding: "4px 8px", borderRadius: 5, border: `1px solid ${theme.borderStrong}`, background: "#fff",
};
