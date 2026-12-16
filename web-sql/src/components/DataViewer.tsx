import { useEffect, useMemo, useState } from "react";
import { apiBatchEdit } from "../api";
import type { ColumnMeta, ForeignKeyInfo, OrderSpec } from "../api";
import { theme, Btn, ErrorBanner, Loading } from "../ui";
import { useColumnDrag } from "./Resizable";
import {
  appendWhereClause, buildFilterExpr, computeColumnStats, formatRowsForCopy, quoteIdent,
} from "../utils/sqlFormat";
import { ValuePanel } from "./ValuePanel";
import { GroupingPanel } from "./GroupingPanel";
import { ExportModal } from "./ExportModal";

export interface DataViewerProps {
  columns: string[];
  columnMeta?: ColumnMeta[];
  typeNames?: string[];
  rows: Record<string, unknown>[];
  loading?: boolean;
  error?: string | null;
  executedSql?: string;

  // Table-specific capabilities (omit for read-only SELECT result sets)
  editable?: boolean;
  readOnlyReason?: string;
  primaryKeys?: string[];
  dbType?: string;
  connectionId?: string;
  schema?: string;
  table?: string;
  importedKeys?: ForeignKeyInfo[];
  exportedKeys?: ForeignKeyInfo[];

  // Server-side filter/sort/pagination hooks (used by TableTab)
  whereClause?: string;
  onApplyWhere?: (where: string) => void;
  orderBy?: OrderSpec[];
  onChangeOrderBy?: (orderBy: OrderSpec[]) => void;
  limit?: number;
  offset?: number;
  hasMore?: boolean;
  totalCount?: number | null;
  countingTotal?: boolean;
  onPageChange?: (offset: number, limit: number) => void;
  onRequestTotalCount?: () => void;
  onRefresh?: () => void;
  onNavigateReference?: (schema: string, table: string, where: string) => void;
}

type Presentation = "grid" | "record" | "json" | "chart";
type RightPanel = null | "value" | "group" | "refs" | "stats";

interface CtxMenu {
  x: number;
  y: number;
  rowIndex: number; // >= 0 for existing row, -1 for inserted draft
  isNewRow: boolean;
  newRowId?: string;
  col: string;
  value: unknown;
}

interface NewRowDraft {
  id: string;
  values: Record<string, unknown>;
}

const CHART_COLORS = ["#007aff", "#0891b2", "#7c3aed", "#d97706", "#059669", "#e41c15", "#5ac8fa", "#db2777"];

export function DataViewer(props: DataViewerProps) {
  const {
    columns, columnMeta, typeNames, rows, loading, error, executedSql,
    editable = false, readOnlyReason, primaryKeys = [], dbType, connectionId, schema, table,
    importedKeys = [], exportedKeys = [],
    whereClause = "", onApplyWhere, orderBy, onChangeOrderBy,
    limit = 100, offset = 0, hasMore = false, totalCount, countingTotal,
    onPageChange, onRequestTotalCount, onRefresh, onNavigateReference,
  } = props;

  // Presentations & sidebars
  const [presentation, setPresentation] = useState<Presentation>("grid");
  const [rightPanel, setRightPanel] = useState<RightPanel>(null);
  const [groupInitCol, setGroupInitCol] = useState<string | null>(null);

  // Filter / Sort / Search / Column visibility
  const [whereInput, setWhereInput] = useState(whereClause);
  const [whereHistory, setWhereHistory] = useState<string[]>([]);
  const [localSearch, setLocalSearch] = useState("");
  const [localOrder, setLocalOrder] = useState<OrderSpec[]>([]);
  const [hiddenCols, setHiddenCols] = useState<Set<string>>(new Set());
  const [pinnedCols, setPinnedCols] = useState<string[]>([]);
  const [showColsMenu, setShowColsMenu] = useState(false);

  // Selection & active cell
  const [selectedRowIndices, setSelectedRowIndices] = useState<Set<number>>(new Set());
  const [activeCell, setActiveCell] = useState<{ rowIndex: number; col: string; isNew?: boolean; newId?: string } | null>(null);
  const [editingCell, setEditingCell] = useState<{ rowIndex: number; col: string; isNew?: boolean; newId?: string } | null>(null);
  const [recordIdx, setRecordIdx] = useState(0);

  // Staging state (CloudBeaver Save / Discard / Script Preview)
  const [autoCommit, setAutoCommit] = useState(false);
  const [stagedEdits, setStagedEdits] = useState<Record<number, Record<string, unknown>>>({});
  const [stagedDeletes, setStagedDeletes] = useState<Set<number>>(new Set());
  const [newRows, setNewRows] = useState<NewRowDraft[]>([]);
  const [saving, setSaving] = useState(false);
  const [actionErr, setActionErr] = useState<string | null>(null);
  const [toast, setToast] = useState<string | null>(null);
  const [scriptPreview, setScriptPreview] = useState<string[] | null>(null);

  // Context menu, export modal, auto-refresh
  const [ctx, setCtx] = useState<CtxMenu | null>(null);
  const [showExport, setShowExport] = useState(false);
  const [autoRefreshSec, setAutoRefreshSec] = useState(0);

  // Chart config
  const [chartType, setChartType] = useState<"bar" | "line" | "pie">("bar");
  const [chartLabelCol, setChartLabelCol] = useState<string>("");
  const [chartValueCol, setChartValueCol] = useState<string>("");

  // Resizable columns (persisted per table)
  const colKey = `ponto-sql-colwidths-${connectionId ?? "ro"}-${schema ?? "x"}.${table ?? "x"}`;
  const [colWidths, setColWidths] = useState<Record<string, number>>(() => {
    try { return JSON.parse(localStorage.getItem(colKey) ?? "{}"); } catch { return {}; }
  });
  useEffect(() => {
    try { setColWidths(JSON.parse(localStorage.getItem(colKey) ?? "{}")); } catch { setColWidths({}); }
  }, [colKey]);
  const dragCol = useColumnDrag();
  const getColWidth = (c: string) => colWidths[c] ?? 190;
  const setColWidth = (c: string, w: number) => {
    setColWidths(prev => {
      const next = { ...prev, [c]: w };
      try { localStorage.setItem(colKey, JSON.stringify(next)); } catch { /* ignore */ }
      return next;
    });
  };
  const resetColWidths = () => {
    setColWidths({});
    try { localStorage.removeItem(colKey); } catch { /* ignore */ }
  };

  const effectiveOrder = orderBy ?? localOrder;
  const setEffectiveOrder = (next: OrderSpec[]) => {
    if (onChangeOrderBy) onChangeOrderBy(next);
    else setLocalOrder(next);
  };

  useEffect(() => { setWhereInput(whereClause); }, [whereClause]);

  // Clear staging when underlying rows reload
  useEffect(() => {
    setStagedEdits({});
    setStagedDeletes(new Set());
    setNewRows([]);
    setSelectedRowIndices(new Set());
    setEditingCell(null);
    setRecordIdx(0);
  }, [rows]);

  // Auto-refresh timer
  useEffect(() => {
    if (!autoRefreshSec || !onRefresh) return;
    const id = setInterval(() => onRefresh(), autoRefreshSec * 1000);
    return () => clearInterval(id);
  }, [autoRefreshSec, onRefresh]);

  // Close context menu on outside click
  useEffect(() => {
    if (!ctx && !showColsMenu) return;
    const close = () => { setCtx(null); setShowColsMenu(false); };
    window.addEventListener("click", close);
    return () => window.removeEventListener("click", close);
  }, [ctx, showColsMenu]);

  const showToast = (msg: string) => {
    setToast(msg);
    setTimeout(() => setToast(cur => (cur === msg ? null : cur)), 2200);
  };

  const colMetaMap = useMemo(() => {
    const m = new Map<string, ColumnMeta>();
    for (const c of columnMeta ?? []) m.set(c.name, c);
    return m;
  }, [columnMeta]);

  const colTypeLabel = (col: string, idx: number): string => {
    const meta = colMetaMap.get(col);
    if (meta) return meta.type;
    if (typeNames && typeNames[idx]) return typeNames[idx];
    return "";
  };

  const pkSet = useMemo(() => new Set(primaryKeys), [primaryKeys]);

  // Visible columns with pinned columns first
  const visibleColumns = useMemo(() => {
    const visible = columns.filter(c => !hiddenCols.has(c));
    const pinned = pinnedCols.filter(c => visible.includes(c));
    const rest = visible.filter(c => !pinned.includes(c));
    return [...pinned, ...rest];
  }, [columns, hiddenCols, pinnedCols]);

  // Effective rows (apply local sort & local search when not server-driven)
  const displayRows = useMemo(() => {
    let list = rows.map((row, origIdx) => ({ row, origIdx }));
    // Client-side sort only when server sort is not provided
    if (!onChangeOrderBy && localOrder.length > 0) {
      list = [...list].sort((a, b) => {
        for (const o of localOrder) {
          const av = a.row[o.column];
          const bv = b.row[o.column];
          if (av === bv) continue;
          if (av == null) return 1;
          if (bv == null) return -1;
          const cmp = typeof av === "number" && typeof bv === "number"
            ? av - bv
            : String(av).localeCompare(String(bv), undefined, { numeric: true });
          if (cmp !== 0) return o.direction === "DESC" ? -cmp : cmp;
        }
        return 0;
      });
    }
    const q = localSearch.trim().toLowerCase();
    if (q) {
      list = list.filter(({ row }) =>
        visibleColumns.some(c => {
          const v = row[c];
          return v != null && String(v).toLowerCase().includes(q);
        })
      );
    }
    return list;
  }, [rows, onChangeOrderBy, localOrder, localSearch, visibleColumns]);

  const stagedCount =
    Object.keys(stagedEdits).length + stagedDeletes.size + newRows.length;

  const hasPk = primaryKeys.length > 0;

  const getCellValue = (origIdx: number, col: string): unknown => {
    if (stagedEdits[origIdx] && col in stagedEdits[origIdx]) {
      return stagedEdits[origIdx][col];
    }
    return rows[origIdx]?.[col];
  };

  const applyFilter = (expr: string) => {
    const trimmed = expr.trim();
    setWhereInput(trimmed);
    if (trimmed) {
      setWhereHistory(prev => [trimmed, ...prev.filter(x => x !== trimmed)].slice(0, 10));
    }
    if (onApplyWhere) {
      onApplyWhere(trimmed);
    } else {
      setLocalSearch(trimmed);
    }
  };

  const toggleColumnSort = (col: string, multi: boolean) => {
    const existing = effectiveOrder.find(o => o.column === col);
    let next: OrderSpec[];
    if (!existing) {
      next = multi ? [...effectiveOrder, { column: col, direction: "ASC" }] : [{ column: col, direction: "ASC" }];
    } else if (existing.direction === "ASC") {
      next = effectiveOrder.map(o => (o.column === col ? { ...o, direction: "DESC" } : o));
    } else {
      next = effectiveOrder.filter(o => o.column !== col);
    }
    setEffectiveOrder(next);
  };

  const setColumnSortDir = (col: string, direction: "ASC" | "DESC") => {
    const rest = effectiveOrder.filter(o => o.column !== col);
    setEffectiveOrder([...rest, { column: col, direction }]);
  };

  const buildPkWhere = (origRow: Record<string, unknown>): Record<string, unknown> => {
    const where: Record<string, unknown> = {};
    for (const pk of primaryKeys) where[pk] = origRow[pk] ?? null;
    return where;
  };

  const stageCellEdit = async (origIdx: number, col: string, newVal: unknown) => {
    if (!editable || readOnlyReason) return;
    if (!hasPk) {
      setActionErr("Tabela sem chave primária: edição de linhas existentes desabilitada por segurança.");
      return;
    }
    const origVal = rows[origIdx]?.[col];
    const unchanged =
      (origVal === null || origVal === undefined) && (newVal === null || newVal === undefined)
        ? true
        : String(origVal ?? "") === String(newVal ?? "") && (origVal == null) === (newVal == null);

    if (autoCommit && connectionId && schema && table) {
      if (unchanged) return;
      setSaving(true); setActionErr(null);
      try {
        await apiBatchEdit({
          connectionId, schema, table,
          inserts: [],
          updates: [{ where: buildPkWhere(rows[origIdx]), set: { [col]: newVal } }],
          deletes: [],
        });
        showToast("Célula salva.");
        onRefresh?.();
      } catch (e: any) {
        setActionErr(e.message);
      }
      setSaving(false);
      return;
    }

    setStagedEdits(prev => {
      const next = { ...prev };
      const rowEdits = { ...(next[origIdx] ?? {}) };
      if (unchanged) delete rowEdits[col];
      else rowEdits[col] = newVal;
      if (Object.keys(rowEdits).length === 0) delete next[origIdx];
      else next[origIdx] = rowEdits;
      return next;
    });
  };

  const stageNewRowEdit = (newId: string, col: string, newVal: unknown) => {
    setNewRows(prev => prev.map(r => (r.id === newId ? { ...r, values: { ...r.values, [col]: newVal } } : r)));
  };

  const addEmptyRow = () => {
    const values: Record<string, unknown> = {};
    for (const c of columns) values[c] = null;
    const id = `new-${Date.now()}-${Math.random().toString(36).slice(2, 6)}`;
    setNewRows(prev => [{ id, values }, ...prev]);
    setActiveCell({ rowIndex: -1, col: columns[0] ?? "", isNew: true, newId: id });
    setEditingCell({ rowIndex: -1, col: columns[0] ?? "", isNew: true, newId: id });
  };

  const duplicateSelectedRows = () => {
    const indices = selectedRowIndices.size > 0
      ? Array.from(selectedRowIndices)
      : activeCell && !activeCell.isNew
        ? [activeCell.rowIndex]
        : [];
    if (indices.length === 0) {
      showToast("Selecione uma linha para duplicar.");
      return;
    }
    const clones: NewRowDraft[] = indices.map((idx, n) => {
      const base: Record<string, unknown> = {};
      for (const c of columns) {
        const meta = colMetaMap.get(c);
        base[c] = meta?.autoIncrement ? null : getCellValue(idx, c);
      }
      return { id: `dup-${Date.now()}-${n}`, values: base };
    });
    setNewRows(prev => [...clones, ...prev]);
    showToast(`${clones.length} linha(s) duplicada(s) em staging.`);
  };

  const markSelectedForDelete = () => {
    if (!hasPk) {
      setActionErr("Tabela sem chave primária: exclusão desabilitada por segurança.");
      return;
    }
    const indices = selectedRowIndices.size > 0
      ? Array.from(selectedRowIndices)
      : activeCell && !activeCell.isNew
        ? [activeCell.rowIndex]
        : [];
    if (indices.length === 0) {
      showToast("Selecione uma linha para excluir.");
      return;
    }
    setStagedDeletes(prev => {
      const next = new Set(prev);
      for (const i of indices) {
        if (next.has(i)) next.delete(i);
        else next.add(i);
      }
      return next;
    });
  };

  const buildBatchPayload = () => {
    const inserts = newRows
      .map(r => {
        const clean: Record<string, unknown> = {};
        for (const [k, v] of Object.entries(r.values)) {
          if (v !== null && v !== undefined && v !== "") clean[k] = v;
        }
        return clean;
      })
      .filter(r => Object.keys(r).length > 0);

    const updates = Object.entries(stagedEdits)
      .filter(([idxStr]) => !stagedDeletes.has(Number(idxStr)))
      .map(([idxStr, set]) => ({
        where: buildPkWhere(rows[Number(idxStr)]),
        set,
      }));

    const deletes = Array.from(stagedDeletes).map(idx => ({
      where: buildPkWhere(rows[idx]),
    }));

    return { inserts, updates, deletes };
  };

  const commitStaged = async (dryRun = false) => {
    if (!connectionId || !schema || !table) return;
    const payload = buildBatchPayload();
    if (payload.inserts.length === 0 && payload.updates.length === 0 && payload.deletes.length === 0) {
      showToast("Nenhuma alteração pendente.");
      return;
    }
    setSaving(true); setActionErr(null);
    try {
      const res = await apiBatchEdit({
        connectionId, schema, table, ...payload, dryRun,
      });
      if (dryRun) {
        setScriptPreview(res.sql);
      } else {
        setStagedEdits({});
        setStagedDeletes(new Set());
        setNewRows([]);
        setScriptPreview(null);
        showToast(`Salvo: +${res.inserted} inserida(s), ${res.updated} atualizada(s), -${res.deleted} excluída(s).`);
        onRefresh?.();
      }
    } catch (e: any) {
      setActionErr(e.message);
    }
    setSaving(false);
  };

  const discardStaged = () => {
    setStagedEdits({});
    setStagedDeletes(new Set());
    setNewRows([]);
    setActionErr(null);
    showToast("Alterações descartadas.");
  };

  // Active cell info for Value Panel
  const activeValueInfo = useMemo(() => {
    if (!activeCell) return { column: null, type: undefined, value: null };
    const colIdx = columns.indexOf(activeCell.col);
    const type = colIdx >= 0 ? colTypeLabel(activeCell.col, colIdx) : undefined;
    if (activeCell.isNew && activeCell.newId) {
      const nr = newRows.find(r => r.id === activeCell.newId);
      return { column: activeCell.col, type, value: nr?.values[activeCell.col] ?? null };
    }
    return { column: activeCell.col, type, value: getCellValue(activeCell.rowIndex, activeCell.col) };
  }, [activeCell, columns, newRows, stagedEdits, rows]);

  // Selected rows data for Copy / Export
  const selectedRowsData = useMemo(() => {
    if (selectedRowIndices.size > 0) {
      return Array.from(selectedRowIndices).sort((a, b) => a - b).map(i => rows[i]).filter(Boolean);
    }
    if (activeCell && !activeCell.isNew && rows[activeCell.rowIndex]) {
      return [rows[activeCell.rowIndex]];
    }
    return [];
  }, [selectedRowIndices, activeCell, rows]);

  const stats = useMemo(
    () => (rightPanel === "stats" ? computeColumnStats(visibleColumns, displayRows.map(d => d.row)) : []),
    [rightPanel, visibleColumns, displayRows],
  );

  // Chart defaults
  const numericCols = useMemo(() => {
    if (rows.length === 0) return [];
    return visibleColumns.filter(c => {
      const sample = rows.find(r => r[c] != null)?.[c];
      return typeof sample === "number" || (typeof sample === "string" && sample.trim() !== "" && !Number.isNaN(Number(sample)));
    });
  }, [visibleColumns, rows]);

  const effectiveLabelCol = chartLabelCol && visibleColumns.includes(chartLabelCol) ? chartLabelCol : (visibleColumns[0] ?? "");
  const effectiveValueCol = chartValueCol && numericCols.includes(chartValueCol) ? chartValueCol : (numericCols[0] ?? visibleColumns[1] ?? visibleColumns[0] ?? "");

  const togglePin = (col: string) => {
    setPinnedCols(prev => prev.includes(col) ? prev.filter(c => c !== col) : [...prev, col]);
  };

  const toggleHide = (col: string) => {
    setHiddenCols(prev => {
      const next = new Set(prev);
      if (next.has(col)) next.delete(col);
      else next.add(col);
      return next;
    });
  };

  const copyAdvanced = (fmt: "tsv" | "csv" | "json" | "sql-insert" | "sql-update" | "sql-in" | "markdown", focusCol?: string) => {
    const target = selectedRowsData.length > 0 ? selectedRowsData : displayRows.map(d => d.row);
    const txt = formatRowsForCopy(fmt, visibleColumns, target, {
      dbType, schema, table, focusColumn: focusCol, primaryKeys,
    });
    navigator.clipboard?.writeText(txt);
    showToast(`Copiado (${fmt.toUpperCase()}) — ${target.length} linha(s).`);
  };

  const currentRecord = displayRows[Math.min(recordIdx, Math.max(0, displayRows.length - 1))];

  return (
    <div className="ds-pane" style={{ height: "100%", background: "#fff", position: "relative" }}>
      {/* Top Filter & Sort Bar (CloudBeaver Data Editor Header) */}
      <div style={{
        display: "flex", alignItems: "center", gap: 6, padding: "6px 10px",
        borderBottom: `1px solid ${theme.border}`, background: "#f5f5f7", flexWrap: "wrap",
        flexShrink: 0,
      }}>
        <div style={{ display: "flex", alignItems: "center", flex: 1, minWidth: 240, gap: 4 }}>
          <span style={{ fontSize: 11, fontWeight: 700, color: theme.muted, fontFamily: "monospace" }}>
            {onApplyWhere ? "WHERE" : "FILTRO"}
          </span>
          <input
            list="ponto-where-history"
            value={whereInput}
            onChange={e => setWhereInput(e.target.value)}
            onKeyDown={e => { if (e.key === "Enter") applyFilter(whereInput); }}
            placeholder={onApplyWhere ? "Ex: status = 'ATIVO' AND valor > 100 (Enter aplica)" : "Filtrar linhas carregadas…"}
            style={{
              flex: 1, fontSize: 12, fontFamily: "ui-monospace, Menlo, Consolas, monospace",
              padding: "4px 8px", borderRadius: 5, border: `1px solid ${theme.borderStrong}`, background: "#fff", outline: "none",
            }}
          />
          <datalist id="ponto-where-history">
            {whereHistory.map(h => <option key={h} value={h} />)}
          </datalist>
          <button onClick={() => applyFilter(whereInput)} style={barBtnPrimary} title="Aplicar filtro">
            Aplicar
          </button>
          {(whereInput || effectiveOrder.length > 0 || localSearch) && (
            <button
              onClick={() => { setWhereInput(""); setLocalSearch(""); onApplyWhere?.(""); setEffectiveOrder([]); }}
              style={barBtn}
              title="Limpar filtros e ordenação"
            >
              Limpar
            </button>
          )}
        </div>

        {onApplyWhere && (
          <input
            value={localSearch}
            onChange={e => setLocalSearch(e.target.value)}
            placeholder="Buscar na página…"
            style={{
              width: 150, fontSize: 12, padding: "4px 8px", borderRadius: 5,
              border: `1px solid ${theme.borderStrong}`, background: "#fff", outline: "none",
            }}
          />
        )}

        {/* Columns visibility / pin popover */}
        <div style={{ position: "relative" }}>
          <button
            onClick={e => { e.stopPropagation(); setShowColsMenu(s => !s); }}
            style={barBtn}
            title="Mostrar/ocultar ou fixar colunas"
          >
            Colunas ({visibleColumns.length}/{columns.length}) ▾
          </button>
          {showColsMenu && (
            <div
              onClick={e => e.stopPropagation()}
              style={{
                position: "absolute", right: 0, top: "100%", marginTop: 4, zIndex: 900,
                background: "#fff", border: `1px solid ${theme.borderStrong}`, borderRadius: 8,
                boxShadow: "0 10px 25px rgba(15,23,42,0.16)", width: 250, maxHeight: 320,
                display: "flex", flexDirection: "column",
              }}
            >
              <div style={{ display: "flex", alignItems: "center", padding: "6px 10px", borderBottom: `1px solid ${theme.border}`, fontSize: 11, fontWeight: 700 }}>
                <span style={{ flex: 1 }}>Colunas</span>
                <button onClick={() => { setHiddenCols(new Set()); setPinnedCols([]); }} style={{ border: "none", background: "none", color: theme.accent, cursor: "pointer", fontSize: 11 }}>
                  Restaurar
                </button>
              </div>
              <div style={{ overflow: "auto", padding: 6 }}>
                {columns.map(c => {
                  const isHidden = hiddenCols.has(c);
                  const isPinned = pinnedCols.includes(c);
                  return (
                    <div key={c} style={{ display: "flex", alignItems: "center", gap: 6, padding: "3px 4px", fontSize: 12 }}>
                      <input type="checkbox" checked={!isHidden} onChange={() => toggleHide(c)} />
                      <span style={{ flex: 1, overflow: "hidden", textOverflow: "ellipsis", whiteSpace: "nowrap" }}>{c}</span>
                      <button
                        onClick={() => togglePin(c)}
                        title={isPinned ? "Desafixar coluna" : "Fixar coluna à esquerda"}
                        style={{
                          border: "none", background: isPinned ? theme.accentSoft : "none",
                          color: isPinned ? theme.accent : theme.muted, cursor: "pointer", borderRadius: 4, fontSize: 11, padding: "1px 5px",
                        }}
                      >
                        📌
                      </button>
                    </div>
                  );
                })}
              </div>
            </div>
          )}
        </div>

        {/* Right panel toggles */}
        <div style={{ display: "flex", gap: 2, borderLeft: `1px solid ${theme.border}`, paddingLeft: 6 }}>
          <button
            onClick={() => setRightPanel(p => (p === "value" ? null : "value"))}
            style={rightPanel === "value" ? barBtnActive : barBtn}
            title="Painel de Valor (inspecionar/editar JSON, XML, Texto, Hex)"
          >
            Valor
          </button>
          <button
            onClick={() => setRightPanel(p => (p === "group" ? null : "group"))}
            style={rightPanel === "group" ? barBtnActive : barBtn}
            title="Painel de Agrupamento (GROUP BY)"
          >
            Agrupar
          </button>
          {(importedKeys.length > 0 || exportedKeys.length > 0) && (
            <button
              onClick={() => setRightPanel(p => (p === "refs" ? null : "refs"))}
              style={rightPanel === "refs" ? barBtnActive : barBtn}
              title="Referências (Foreign Keys)"
            >
              Refs ({importedKeys.length + exportedKeys.length})
            </button>
          )}
          <button
            onClick={() => setRightPanel(p => (p === "stats" ? null : "stats"))}
            style={rightPanel === "stats" ? barBtnActive : barBtn}
            title="Estatísticas das colunas e SQL executado"
          >
            Info
          </button>
        </div>
      </div>

      {/* Active Sort Chips */}
      {effectiveOrder.length > 0 && (
        <div style={{
          display: "flex", alignItems: "center", gap: 6, padding: "4px 10px",
          borderBottom: `1px solid ${theme.border}`, background: "#fff", fontSize: 11, flexWrap: "wrap",
        }}>
          <span style={{ color: theme.muted, fontWeight: 600 }}>ORDER BY:</span>
          {effectiveOrder.map(o => (
            <span key={o.column} style={{
              display: "inline-flex", alignItems: "center", gap: 4, padding: "1px 8px",
              borderRadius: 99, background: theme.accentSoft, color: theme.accent, fontWeight: 600,
            }}>
              {o.column} {o.direction === "ASC" ? "↑" : "↓"}
              <button
                onClick={() => setEffectiveOrder(effectiveOrder.filter(x => x.column !== o.column))}
                style={{ border: "none", background: "none", color: theme.accent, cursor: "pointer", padding: 0, fontSize: 11 }}
              >
                ×
              </button>
            </span>
          ))}
        </div>
      )}

      {Object.keys(colWidths).length > 0 && (
        <div style={{
          display: "flex", alignItems: "center", gap: 6, padding: "3px 10px",
          borderBottom: `1px solid ${theme.border}`, background: "#fffbeb", fontSize: 11,
        }}>
          <span style={{ color: theme.warn }}>↔ Colunas redimensionadas</span>
          <button
            onClick={resetColWidths}
            style={{ border: "none", background: "none", color: theme.accent, cursor: "pointer", fontWeight: 700, fontSize: 11, padding: 0, textDecoration: "underline" }}
          >
            Redefinir largura
          </button>
        </div>
      )}

      {(error || actionErr) && (
        <div style={{ padding: "0 10px" }}>
          <ErrorBanner msg={error || actionErr} />
        </div>
      )}

      {/* Main Middle Area: Left Presentation Bar + Center Content + Right Contextual Panel */}
      <div style={{ flex: 1, display: "flex", minHeight: 0, overflow: "hidden" }}>
        {/* Left Presentation Switcher (CloudBeaver Left Sidebar) */}
        <div style={{
          width: 42, background: "#f5f5f7", borderRight: `1px solid ${theme.border}`,
          display: "flex", flexDirection: "column", alignItems: "center", paddingTop: 6, gap: 4,
        }}>
          {([
            { id: "grid", icon: "▤", label: "Grade (Planilha)" },
            { id: "record", icon: "☰", label: "Registro (Vertical)" },
            { id: "json", icon: "{}", label: "JSON / Texto" },
            { id: "chart", icon: "📊", label: "Gráfico" },
          ] as { id: Presentation; icon: string; label: string }[]).map(p => (
            <button
              key={p.id}
              onClick={() => setPresentation(p.id)}
              title={p.label}
              style={{
                width: 32, height: 32, borderRadius: 6, border: "none", cursor: "pointer",
                background: presentation === p.id ? theme.accentSoft : "transparent",
                color: presentation === p.id ? theme.accent : theme.muted,
                fontWeight: 700, fontSize: p.id === "json" ? 11 : 14,
              }}
            >
              {p.icon}
            </button>
          ))}
        </div>

        {/* Center View */}
        <div className="ds-scroll" style={{ position: "relative" }}>
          {loading ? (
            <Loading msg="Carregando dados…" />
          ) : presentation === "grid" ? (
            displayRows.length === 0 && newRows.length === 0 ? (
              <div style={{ padding: 24, color: theme.muted, fontSize: 13 }}>(sem linhas para exibir)</div>
            ) : (
              <table style={{ borderCollapse: "collapse", width: "max-content", minWidth: "100%", fontSize: 12, tableLayout: "fixed" }}>
                <colgroup>
                  <col style={{ width: 32 }} />
                  <col style={{ width: 42 }} />
                  {visibleColumns.map(c => <col key={c} style={{ width: getColWidth(c) }} />)}
                </colgroup>
                <thead>
                  <tr>
                    <th style={{ ...thStyle, width: 32, textAlign: "center", left: 0, zIndex: 4 }}>
                      <input
                        type="checkbox"
                        checked={displayRows.length > 0 && selectedRowIndices.size === displayRows.length}
                        onChange={e => {
                          if (e.target.checked) setSelectedRowIndices(new Set(displayRows.map(d => d.origIdx)));
                          else setSelectedRowIndices(new Set());
                        }}
                      />
                    </th>
                    <th style={{ ...thStyle, width: 42, textAlign: "right", color: theme.muted }}>#</th>
                    {visibleColumns.map((c, idx) => {
                      const sortSpec = effectiveOrder.find(o => o.column === c);
                      const sortIdx = effectiveOrder.findIndex(o => o.column === c);
                      const meta = colMetaMap.get(c);
                      const isPk = pkSet.has(c) || meta?.primaryKey;
                      const isFk = meta?.foreignKey;
                      const isPinned = pinnedCols.includes(c);
                      const tLabel = colTypeLabel(c, idx);
                      return (
                        <th
                          key={c}
                          onClick={e => toggleColumnSort(c, e.ctrlKey || e.metaKey)}
                          onMouseDown={e => {
                            // clicking the resizer handle must not sort
                            if ((e.target as HTMLElement).classList?.contains("ds-col-resizer")) return;
                          }}
                          title={`${c}${tLabel ? ` (${tLabel})` : ""}\nClique para ordenar · Ctrl/Cmd+Clique para ordenação multi-coluna`}
                          style={{
                            ...thStyle,
                            cursor: "pointer",
                            background: isPinned ? "#e5f0ff" : "#f5f5f7",
                            userSelect: "none",
                          }}
                        >
                          <div style={{ display: "flex", alignItems: "center", gap: 4 }}>
                            {isPinned && <span style={{ fontSize: 10 }}>📌</span>}
                            {isPk && <span title="Chave primária" style={{ fontSize: 10 }}>🔑</span>}
                            {isFk && <span title="Chave estrangeira" style={{ fontSize: 10 }}>🔗</span>}
                            <span>{c}</span>
                            {tLabel && (
                              <span style={{ fontSize: 10, color: theme.muted, fontWeight: 400, fontFamily: "monospace" }}>
                                {tLabel}
                              </span>
                            )}
                            {sortSpec && (
                              <span style={{ color: theme.accent, fontSize: 11, marginLeft: 2 }}>
                                {sortSpec.direction === "ASC" ? "↑" : "↓"}
                                {effectiveOrder.length > 1 ? sortIdx + 1 : ""}
                              </span>
                            )}
                          </div>
                          <div
                            className="ds-col-resizer"
                            title="Arraste para redimensionar"
                            onMouseDown={e => {
                              e.stopPropagation();
                              e.preventDefault();
                              const startX = e.clientX;
                              const startWidth = getColWidth(c);
                              dragCol(startX, startWidth, dx => setColWidth(c, Math.max(64, startWidth + dx)));
                            }}
                            onClick={e => e.stopPropagation()}
                          />
                        </th>
                      );
                    })}
                  </tr>
                </thead>
                <tbody>
                  {/* Newly added staged rows */}
                  {newRows.map(nr => (
                    <tr key={nr.id} style={{ background: "#ecfdf5" }}>
                      <td style={{ ...tdStyle, textAlign: "center" }}>
                        <button
                          onClick={() => setNewRows(prev => prev.filter(x => x.id !== nr.id))}
                          title="Remover linha nova"
                          style={{ border: "none", background: "none", color: theme.danger, cursor: "pointer", fontSize: 11 }}
                        >
                          ✕
                        </button>
                      </td>
                      <td style={{ ...tdStyle, textAlign: "right", color: theme.ok, fontWeight: 700 }}>＋</td>
                      {visibleColumns.map(c => {
                        const val = nr.values[c];
                        const isEditing = editingCell?.isNew && editingCell.newId === nr.id && editingCell.col === c;
                        return (
                          <td
                            key={c}
                            onClick={() => setActiveCell({ rowIndex: -1, col: c, isNew: true, newId: nr.id })}
                            onDoubleClick={() => setEditingCell({ rowIndex: -1, col: c, isNew: true, newId: nr.id })}
                            style={{ ...tdStyle }}
                          >
                            {isEditing ? (
                              <input
                                autoFocus
                                defaultValue={val == null ? "" : String(val)}
                                onBlur={e => {
                                  stageNewRowEdit(nr.id, c, e.target.value === "" ? null : e.target.value);
                                  setEditingCell(null);
                                }}
                                onKeyDown={e => {
                                  if (e.key === "Enter") (e.target as HTMLInputElement).blur();
                                  if (e.key === "Escape") setEditingCell(null);
                                }}
                                style={cellInputStyle}
                              />
                            ) : (
                              <span style={{ fontFamily: "monospace", fontSize: 11 }}>
                                {val == null ? <span style={{ color: theme.muted, fontStyle: "italic" }}>NULL</span> : String(val)}
                              </span>
                            )}
                          </td>
                        );
                      })}
                    </tr>
                  ))}

                  {/* Existing rows */}
                  {displayRows.map(({ origIdx }, viewIdx) => {
                    const isSelected = selectedRowIndices.has(origIdx);
                    const isDeleted = stagedDeletes.has(origIdx);
                    const rowEdits = stagedEdits[origIdx];
                    return (
                      <tr
                        key={origIdx}
                        style={{
                          background: isDeleted
                            ? "#fee2e2"
                            : isSelected
                              ? "#e5f0ff"
                              : viewIdx % 2
                                ? "#f5f5f7"
                                : "#fff",
                          textDecoration: isDeleted ? "line-through" : "none",
                          opacity: isDeleted ? 0.72 : 1,
                        }}
                      >
                        <td style={{ ...tdStyle, textAlign: "center" }}>
                          <input
                            type="checkbox"
                            checked={isSelected}
                            onChange={e => {
                              setSelectedRowIndices(prev => {
                                const next = new Set(prev);
                                if (e.target.checked) next.add(origIdx);
                                else next.delete(origIdx);
                                return next;
                              });
                            }}
                          />
                        </td>
                        <td style={{ ...tdStyle, textAlign: "right", color: theme.muted, fontFamily: "monospace", fontSize: 11 }}>
                          {offset + origIdx + 1}
                        </td>
                        {visibleColumns.map(c => {
                          const val = getCellValue(origIdx, c);
                          const isModified = !!rowEdits && c in rowEdits;
                          const isActive = activeCell && !activeCell.isNew && activeCell.rowIndex === origIdx && activeCell.col === c;
                          const isEditing = editingCell && !editingCell.isNew && editingCell.rowIndex === origIdx && editingCell.col === c;
                          const isSearchHit = localSearch.trim() !== "" && val != null && String(val).toLowerCase().includes(localSearch.trim().toLowerCase());
                          const isPinned = pinnedCols.includes(c);
                          return (
                            <td
                              key={c}
                              onClick={() => setActiveCell({ rowIndex: origIdx, col: c })}
                              onDoubleClick={() => {
                                if (editable && !readOnlyReason && hasPk && !isDeleted) {
                                  setEditingCell({ rowIndex: origIdx, col: c });
                                } else {
                                  setActiveCell({ rowIndex: origIdx, col: c });
                                  setRightPanel("value");
                                }
                              }}
                              onContextMenu={e => {
                                e.preventDefault();
                                setActiveCell({ rowIndex: origIdx, col: c });
                                setCtx({ x: e.clientX, y: e.clientY, rowIndex: origIdx, isNewRow: false, col: c, value: val });
                              }}
                              title={val == null ? "NULL" : String(val)}
                              style={{
                                ...tdStyle,
                                                                background: isModified
                                  ? "#fef3c7"
                                  : isSearchHit
                                    ? "#fef08a"
                                    : isPinned
                                      ? "rgba(239,246,255,0.45)"
                                      : undefined,
                                outline: isActive ? `2px solid ${theme.accent}` : undefined,
                                outlineOffset: -2,
                              }}
                            >
                              {isEditing ? (
                                <input
                                  autoFocus
                                  defaultValue={val == null ? "" : String(val)}
                                  onBlur={e => {
                                    stageCellEdit(origIdx, c, e.target.value);
                                    setEditingCell(null);
                                  }}
                                  onKeyDown={e => {
                                    if (e.key === "Enter") (e.target as HTMLInputElement).blur();
                                    if (e.key === "Escape") setEditingCell(null);
                                  }}
                                  style={cellInputStyle}
                                />
                              ) : (
                                <div style={{
                                  fontFamily: "ui-monospace, Menlo, Consolas, monospace", fontSize: 11,
                                  overflow: "hidden", textOverflow: "ellipsis", whiteSpace: "nowrap",
                                }}>
                                  {val === null || val === undefined ? (
                                    <span style={{ color: "#6e6e73", fontStyle: "italic" }}>NULL</span>
                                  ) : typeof val === "boolean" ? (
                                    <span style={{ color: val ? theme.ok : theme.danger, fontWeight: 600 }}>{String(val)}</span>
                                  ) : typeof val === "number" ? (
                                    <span style={{ color: "#0369a1" }}>{val}</span>
                                  ) : (
                                    String(val)
                                  )}
                                </div>
                              )}
                            </td>
                          );
                        })}
                      </tr>
                    );
                  })}
                </tbody>
              </table>
            )
          ) : presentation === "record" ? (
            /* Record Mode (CloudBeaver vertical single-row view) */
            displayRows.length === 0 ? (
              <div style={{ padding: 24, color: theme.muted, fontSize: 13 }}>(sem registros)</div>
            ) : (
              <div style={{ padding: 12 }}>
                <div style={{ display: "flex", alignItems: "center", gap: 8, marginBottom: 10 }}>
                  <Btn variant="ghost" disabled={recordIdx <= 0} onClick={() => setRecordIdx(i => Math.max(0, i - 1))}>← Anterior</Btn>
                  <span style={{ fontSize: 12, fontWeight: 600 }}>
                    Registro {Math.min(recordIdx + 1, displayRows.length)} de {displayRows.length}
                  </span>
                  <Btn variant="ghost" disabled={recordIdx >= displayRows.length - 1} onClick={() => setRecordIdx(i => Math.min(displayRows.length - 1, i + 1))}>Próximo →</Btn>
                </div>
                <table style={{ borderCollapse: "collapse", width: "100%", fontSize: 12 }}>
                  <thead>
                    <tr>
                      <th style={{ ...thStyle, width: 220 }}>Coluna</th>
                      <th style={{ ...thStyle, width: 130 }}>Tipo</th>
                      <th style={thStyle}>Valor</th>
                    </tr>
                  </thead>
                  <tbody>
                    {visibleColumns.map((c, idx) => {
                      const val = getCellValue(currentRecord.origIdx, c);
                      const isModified = !!stagedEdits[currentRecord.origIdx] && c in stagedEdits[currentRecord.origIdx];
                      return (
                        <tr key={c} style={{ background: isModified ? "#fef3c7" : idx % 2 ? "#f5f5f7" : "#fff" }}>
                          <td style={{ ...tdStyle, fontWeight: 600 }}>
                            {pkSet.has(c) ? "🔑 " : ""}{c}
                          </td>
                          <td style={{ ...tdStyle, fontFamily: "monospace", fontSize: 11, color: theme.muted }}>
                            {colTypeLabel(c, idx)}
                          </td>
                          <td style={tdStyle}>
                            {editable && !readOnlyReason && hasPk ? (
                              <input
                                key={`${currentRecord.origIdx}-${c}-${String(val)}`}
                                defaultValue={val == null ? "" : String(val)}
                                placeholder={val == null ? "NULL" : ""}
                                onBlur={e => {
                                  if (val == null && e.target.value === "") return;
                                  stageCellEdit(currentRecord.origIdx, c, e.target.value);
                                }}
                                style={{ ...cellInputStyle, border: `1px solid ${theme.border}` }}
                              />
                            ) : (
                              <span style={{ fontFamily: "monospace", fontSize: 12, whiteSpace: "pre-wrap", wordBreak: "break-word" }}>
                                {val == null ? <span style={{ color: theme.muted, fontStyle: "italic" }}>NULL</span> : String(val)}
                              </span>
                            )}
                          </td>
                        </tr>
                      );
                    })}
                  </tbody>
                </table>
              </div>
            )
          ) : presentation === "json" ? (
            /* JSON Document Presentation */
            <div style={{ padding: 12, minHeight: 0, boxSizing: "border-box", display: "flex", flexDirection: "column", gap: 8, flex: 1 }}>
              <div style={{ display: "flex", alignItems: "center", gap: 8, flexShrink: 0 }}>
                <span style={{ fontSize: 12, color: theme.muted }}>{displayRows.length} registro(s) em JSON</span>
                <button
                  onClick={() => {
                    navigator.clipboard?.writeText(JSON.stringify(displayRows.map(d => d.row), null, 2));
                    showToast("JSON copiado.");
                  }}
                  style={barBtn}
                >
                  Copiar JSON
                </button>
              </div>
              <pre style={{
                flex: 1, margin: 0, padding: 12, overflow: "auto", borderRadius: 8,
                background: "#1d1d1f", color: "#e5e5ea", fontSize: 12,
                fontFamily: "ui-monospace, Menlo, Consolas, monospace", lineHeight: 1.5,
              }}>
                {JSON.stringify(displayRows.map(d => d.row), null, 2)}
              </pre>
            </div>
          ) : (
            /* Chart Presentation (Bar / Line / Pie SVG) */
            <div style={{ padding: 16, display: "flex", flexDirection: "column", gap: 12, minHeight: 0 }}>
              <div style={{ display: "flex", gap: 10, alignItems: "center", flexWrap: "wrap", fontSize: 12 }}>
                <label style={{ display: "flex", alignItems: "center", gap: 4 }}>
                  Tipo:
                  <select value={chartType} onChange={e => setChartType(e.target.value as any)} style={selectSm}>
                    <option value="bar">Barras</option>
                    <option value="line">Linha</option>
                    <option value="pie">Pizza</option>
                  </select>
                </label>
                <label style={{ display: "flex", alignItems: "center", gap: 4 }}>
                  Rótulo (X):
                  <select value={effectiveLabelCol} onChange={e => setChartLabelCol(e.target.value)} style={selectSm}>
                    {visibleColumns.map(c => <option key={c} value={c}>{c}</option>)}
                  </select>
                </label>
                <label style={{ display: "flex", alignItems: "center", gap: 4 }}>
                  Valor (Y):
                  <select value={effectiveValueCol} onChange={e => setChartValueCol(e.target.value)} style={selectSm}>
                    {visibleColumns.map(c => <option key={c} value={c}>{c}</option>)}
                  </select>
                </label>
              </div>
              <SimpleChart
                type={chartType}
                data={displayRows.slice(0, 40).map(d => ({
                  label: String(d.row[effectiveLabelCol] ?? "NULL"),
                  value: Number(d.row[effectiveValueCol] ?? 0) || 0,
                }))}
              />
            </div>
          )}
        </div>

        {/* Right Contextual Panels */}
        {rightPanel === "value" && (
          <ValuePanel
            column={activeValueInfo.column}
            columnType={activeValueInfo.type}
            value={activeValueInfo.value}
            editable={editable && !readOnlyReason && (!!activeCell?.isNew || hasPk)}
            onApply={newVal => {
              if (!activeCell) return;
              if (activeCell.isNew && activeCell.newId) stageNewRowEdit(activeCell.newId, activeCell.col, newVal);
              else stageCellEdit(activeCell.rowIndex, activeCell.col, newVal);
            }}
            onClose={() => setRightPanel(null)}
          />
        )}

        {rightPanel === "group" && (
          <GroupingPanel
            columns={columns}
            rows={rows}
            serverContext={connectionId && schema && table ? { connectionId, schema, table, where: whereClause } : undefined}
            initialGroupColumn={groupInitCol}
            onClose={() => setRightPanel(null)}
          />
        )}

        {rightPanel === "refs" && (
          <div
            className="ds-pane"
            style={{
              width: 310, minWidth: 250, background: "#fff", borderLeft: `1px solid ${theme.border}`,
              fontSize: 12,
            }}
          >
            <div style={{ display: "flex", alignItems: "center", padding: "8px 10px", borderBottom: `1px solid ${theme.border}`, background: "#f5f5f7", fontWeight: 700, flexShrink: 0 }}>
              <span style={{ flex: 1 }}>Referências (Foreign Keys)</span>
              <button onClick={() => setRightPanel(null)} style={{ border: "none", background: "none", cursor: "pointer", color: theme.muted }}>✕</button>
            </div>
            <div className="ds-scroll" style={{ padding: 10, display: "flex", flexDirection: "column", gap: 12 }}>
              <div>
                <div style={{ fontSize: 11, fontWeight: 700, color: theme.muted, marginBottom: 6 }}>TABELAS REFERENCIADAS (SAÍDA)</div>
                {importedKeys.length === 0 ? (
                  <div style={{ color: theme.muted, fontSize: 11 }}>Nenhuma FK de saída.</div>
                ) : importedKeys.map((fk, i) => {
                  const activeRow = activeCell && !activeCell.isNew ? rows[activeCell.rowIndex] : rows[0];
                  const val = activeRow?.[fk.fkColumn];
                  return (
                    <div key={i} style={{ padding: 8, border: `1px solid ${theme.border}`, borderRadius: 6, marginBottom: 6 }}>
                      <div style={{ fontWeight: 600, fontSize: 12 }}>{fk.fkColumn} → {fk.pkSchema || schema}.{fk.pkTable}.{fk.pkColumn}</div>
                      <div style={{ fontSize: 11, color: theme.muted, marginTop: 2 }}>{fk.name}</div>
                      {onNavigateReference && val != null && (
                        <button
                          onClick={() => onNavigateReference(fk.pkSchema || schema || "", fk.pkTable, buildFilterExpr(dbType, fk.pkColumn, "=", val))}
                          style={{ ...barBtn, marginTop: 6, fontSize: 11 }}
                        >
                          Abrir {fk.pkTable} onde {fk.pkColumn} = {String(val)} ↗
                        </button>
                      )}
                    </div>
                  );
                })}
              </div>
              <div>
                <div style={{ fontSize: 11, fontWeight: 700, color: theme.muted, marginBottom: 6 }}>REFERENCIADA POR (ENTRADA)</div>
                {exportedKeys.length === 0 ? (
                  <div style={{ color: theme.muted, fontSize: 11 }}>Nenhuma tabela referencia esta.</div>
                ) : exportedKeys.map((fk, i) => {
                  const activeRow = activeCell && !activeCell.isNew ? rows[activeCell.rowIndex] : rows[0];
                  const val = activeRow?.[fk.pkColumn];
                  return (
                    <div key={i} style={{ padding: 8, border: `1px solid ${theme.border}`, borderRadius: 6, marginBottom: 6 }}>
                      <div style={{ fontWeight: 600, fontSize: 12 }}>{fk.fkSchema || schema}.{fk.fkTable}.{fk.fkColumn} → {fk.pkColumn}</div>
                      <div style={{ fontSize: 11, color: theme.muted, marginTop: 2 }}>{fk.name}</div>
                      {onNavigateReference && val != null && (
                        <button
                          onClick={() => onNavigateReference(fk.fkSchema || schema || "", fk.fkTable, buildFilterExpr(dbType, fk.fkColumn, "=", val))}
                          style={{ ...barBtn, marginTop: 6, fontSize: 11 }}
                        >
                          Ver filhos em {fk.fkTable} ({fk.fkColumn} = {String(val)}) ↗
                        </button>
                      )}
                    </div>
                  );
                })}
              </div>
            </div>
          </div>
        )}

        {rightPanel === "stats" && (
          <div
            className="ds-pane"
            style={{
              width: 340, minWidth: 270, background: "#fff", borderLeft: `1px solid ${theme.border}`,
              fontSize: 12,
            }}
          >
            <div style={{ display: "flex", alignItems: "center", padding: "8px 10px", borderBottom: `1px solid ${theme.border}`, background: "#f5f5f7", fontWeight: 700, flexShrink: 0 }}>
              <span style={{ flex: 1 }}>Estatísticas & SQL</span>
              <button onClick={() => setRightPanel(null)} style={{ border: "none", background: "none", cursor: "pointer", color: theme.muted }}>✕</button>
            </div>
            <div className="ds-scroll" style={{ padding: 10, display: "flex", flexDirection: "column", gap: 10 }}>
              {executedSql && (
                <div>
                  <div style={{ fontSize: 11, fontWeight: 700, color: theme.muted, marginBottom: 4 }}>SQL EXECUTADO</div>
                  <pre style={{
                    margin: 0, padding: 8, background: "#1d1d1f", color: "#e5e5ea", borderRadius: 6,
                    fontSize: 11, overflow: "auto", whiteSpace: "pre-wrap", wordBreak: "break-word",
                  }}>{executedSql}</pre>
                </div>
              )}
              <div>
                <div style={{ fontSize: 11, fontWeight: 700, color: theme.muted, marginBottom: 4 }}>ESTATÍSTICAS DA PÁGINA ({displayRows.length} linhas)</div>
                {stats.map(s => (
                  <div key={s.column} style={{ padding: "6px 8px", border: `1px solid ${theme.border}`, borderRadius: 6, marginBottom: 6, fontSize: 11 }}>
                    <div style={{ fontWeight: 700, marginBottom: 2 }}>{s.column}</div>
                    <div style={{ color: theme.muted, display: "flex", gap: 8, flexWrap: "wrap" }}>
                      <span>Não-nulos: <b>{s.nonNull}</b></span>
                      <span>Nulos: <b>{s.nulls}</b></span>
                      <span>Distintos: <b>{s.distinct}</b></span>
                    </div>
                    {(s.min !== undefined || s.sum !== undefined) && (
                      <div style={{ color: theme.muted, display: "flex", gap: 8, flexWrap: "wrap", marginTop: 2, fontFamily: "monospace" }}>
                        {s.min !== undefined && <span>Min: {String(s.min).slice(0, 24)}</span>}
                        {s.max !== undefined && <span>Max: {String(s.max).slice(0, 24)}</span>}
                        {s.avg !== undefined && <span>Média: {s.avg}</span>}
                        {s.sum !== undefined && <span>Soma: {s.sum}</span>}
                      </div>
                    )}
                  </div>
                ))}
              </div>
            </div>
          </div>
        )}
      </div>

      {/* Bottom CloudBeaver Data Editor Footer Toolbar */}
      <div style={{
        display: "flex", alignItems: "center", gap: 6, padding: "6px 10px",
        borderTop: `1px solid ${theme.border}`, background: "#f5f5f7", flexWrap: "wrap", fontSize: 12,
        flexShrink: 0,
      }}>
        {/* Row Manipulation Actions */}
        {editable && !readOnlyReason && (
          <div style={{ display: "flex", alignItems: "center", gap: 4, borderRight: `1px solid ${theme.border}`, paddingRight: 8 }}>
            <button onClick={addEmptyRow} style={barBtn} title="Adicionar nova linha">＋ Nova</button>
            <button onClick={duplicateSelectedRows} style={barBtn} title="Duplicar linha selecionada">⧉ Duplicar</button>
            <button onClick={markSelectedForDelete} disabled={!hasPk} style={{ ...barBtn, color: theme.danger }} title="Marcar linha(s) para exclusão">🗑 Excluir</button>

            {stagedCount > 0 && (
              <>
                <button onClick={() => commitStaged(false)} disabled={saving} style={{ ...barBtnPrimary, background: theme.ok }}>
                  {saving ? "Salvando…" : `💾 Salvar (${stagedCount})`}
                </button>
                <button onClick={() => commitStaged(true)} disabled={saving} style={barBtn} title="Visualizar script SQL das alterações">
                  &lt;/&gt; Script
                </button>
                <button onClick={discardStaged} disabled={saving} style={barBtn} title="Descartar alterações pendentes">
                  ↶ Descartar
                </button>
              </>
            )}

            <label style={{ display: "inline-flex", alignItems: "center", gap: 4, fontSize: 11, color: theme.muted, marginLeft: 4 }} title="Quando ativo, cada célula editada é salva imediatamente no banco">
              <input type="checkbox" checked={autoCommit} onChange={e => setAutoCommit(e.target.checked)} />
              Auto-commit
            </label>
          </div>
        )}

        {readOnlyReason && (
          <span style={{ fontSize: 11, color: theme.muted, borderRight: `1px solid ${theme.border}`, paddingRight: 8 }}>
            🔒 {readOnlyReason}
          </span>
        )}

        {/* Refresh & Auto-refresh */}
        {onRefresh && (
          <div style={{ display: "flex", alignItems: "center", gap: 4 }}>
            <button onClick={onRefresh} disabled={loading} style={barBtn} title="Recarregar dados">↻ Atualizar</button>
            <select
              value={autoRefreshSec}
              onChange={e => setAutoRefreshSec(Number(e.target.value))}
              title="Auto-refresh"
              style={selectSm}
            >
              <option value={0}>Auto: Off</option>
              <option value={5}>5s</option>
              <option value={15}>15s</option>
              <option value={30}>30s</option>
              <option value={60}>60s</option>
            </select>
          </div>
        )}

        {/* Export */}
        <button onClick={() => setShowExport(true)} disabled={rows.length === 0} style={barBtn} title="Exportar CSV, TSV, JSON, SQL, Markdown, HTML ou XML">
          ⬇ Exportar
        </button>

        {toast && (
          <span style={{ fontSize: 11, color: theme.ok, fontWeight: 600, marginLeft: 4 }}>{toast}</span>
        )}

        <div style={{ flex: 1 }} />

        {/* Pagination & Row Count */}
        {onPageChange ? (
          <div style={{ display: "flex", alignItems: "center", gap: 6 }}>
            <select
              value={limit}
              onChange={e => onPageChange(0, Number(e.target.value))}
              title="Linhas por página (Fetch size)"
              style={selectSm}
            >
              {[50, 100, 200, 500, 1000].map(sz => <option key={sz} value={sz}>{sz} / pág</option>)}
            </select>
            <span style={{ fontSize: 11, color: theme.muted, fontFamily: "monospace" }}>
              {rows.length === 0 ? "0" : `${offset + 1}–${offset + rows.length}`}
              {totalCount != null ? ` de ${totalCount}` : hasMore ? "+" : ""}
            </span>
            {onRequestTotalCount && (
              <button onClick={onRequestTotalCount} disabled={countingTotal} style={barBtn} title="Calcular COUNT(*) exato no banco">
                {countingTotal ? "…" : "Σ Contar"}
              </button>
            )}
            <button onClick={() => onPageChange(Math.max(0, offset - limit), limit)} disabled={offset === 0 || loading} style={barBtn}>←</button>
            <button onClick={() => onPageChange(offset + limit, limit)} disabled={!hasMore || loading} style={barBtn}>→</button>
          </div>
        ) : (
          <span style={{ fontSize: 11, color: theme.muted, fontFamily: "monospace" }}>
            {displayRows.length} de {rows.length} linha(s)
            {selectedRowIndices.size > 0 ? ` · ${selectedRowIndices.size} selecionada(s)` : ""}
          </span>
        )}
      </div>

      {/* Cell Right-click Context Menu (CloudBeaver style) */}
      {ctx && (
        <div
          onClick={e => e.stopPropagation()}
          style={{
            position: "fixed",
            left: Math.min(ctx.x, window.innerWidth - 250),
            top: Math.min(ctx.y, window.innerHeight - 380),
            zIndex: 1100, background: "#fff", border: `1px solid ${theme.borderStrong}`,
            borderRadius: 8, boxShadow: "0 12px 30px rgba(15,23,42,0.18)",
            minWidth: 230, padding: "4px 0", fontSize: 12,
          }}
        >
          <button style={ctxBtn} onClick={() => { navigator.clipboard?.writeText(ctx.value == null ? "NULL" : String(ctx.value)); showToast("Valor copiado."); setCtx(null); }}>
            📋 Copiar valor
          </button>
          <button style={ctxBtn} onClick={() => { copyAdvanced("tsv", ctx.col); setCtx(null); }}>
            📋 Cópia Avançada → TSV
          </button>
          <button style={ctxBtn} onClick={() => { copyAdvanced("csv", ctx.col); setCtx(null); }}>
            📋 Cópia Avançada → CSV
          </button>
          <button style={ctxBtn} onClick={() => { copyAdvanced("json", ctx.col); setCtx(null); }}>
            📋 Cópia Avançada → JSON
          </button>
          <button style={ctxBtn} onClick={() => { copyAdvanced("sql-insert", ctx.col); setCtx(null); }}>
            📋 Cópia Avançada → SQL INSERT
          </button>
          <button style={ctxBtn} onClick={() => { copyAdvanced("sql-update", ctx.col); setCtx(null); }}>
            📋 Cópia Avançada → SQL UPDATE
          </button>
          <button style={ctxBtn} onClick={() => { copyAdvanced("sql-in", ctx.col); setCtx(null); }}>
            📋 Cópia Avançada → WHERE {ctx.col} IN (...)
          </button>
          <button style={ctxBtn} onClick={() => { copyAdvanced("markdown", ctx.col); setCtx(null); }}>
            📋 Cópia Avançada → Markdown
          </button>

          {onApplyWhere && (
            <>
              <div style={ctxSep} />
              <div style={{ padding: "2px 12px", fontSize: 10, fontWeight: 700, color: theme.muted }}>FILTRAR POR {quoteIdent(dbType, ctx.col)}</div>
              {ctx.value == null ? (
                <>
                  <button style={ctxBtn} onClick={() => { applyFilter(appendWhereClause(whereInput, buildFilterExpr(dbType, ctx.col, "IS NULL", null))); setCtx(null); }}>
                    Filtrar: IS NULL
                  </button>
                  <button style={ctxBtn} onClick={() => { applyFilter(appendWhereClause(whereInput, buildFilterExpr(dbType, ctx.col, "IS NOT NULL", null))); setCtx(null); }}>
                    Filtrar: IS NOT NULL
                  </button>
                </>
              ) : (
                <>
                  <button style={ctxBtn} onClick={() => { applyFilter(appendWhereClause(whereInput, buildFilterExpr(dbType, ctx.col, "=", ctx.value))); setCtx(null); }}>
                    Filtrar: = {String(ctx.value).slice(0, 24)}
                  </button>
                  <button style={ctxBtn} onClick={() => { applyFilter(appendWhereClause(whereInput, buildFilterExpr(dbType, ctx.col, "!=", ctx.value))); setCtx(null); }}>
                    Filtrar: != {String(ctx.value).slice(0, 24)}
                  </button>
                  <button style={ctxBtn} onClick={() => { applyFilter(appendWhereClause(whereInput, buildFilterExpr(dbType, ctx.col, "LIKE", ctx.value))); setCtx(null); }}>
                    Filtrar: LIKE '%…%'
                  </button>
                </>
              )}
            </>
          )}

          <div style={ctxSep} />
          <button style={ctxBtn} onClick={() => { setColumnSortDir(ctx.col, "ASC"); setCtx(null); }}>↑ Ordenar crescente</button>
          <button style={ctxBtn} onClick={() => { setColumnSortDir(ctx.col, "DESC"); setCtx(null); }}>↓ Ordenar decrescente</button>
          <button style={ctxBtn} onClick={() => { setRightPanel("value"); setCtx(null); }}>🔎 Abrir no Painel de Valor</button>
          <button style={ctxBtn} onClick={() => { setGroupInitCol(ctx.col); setRightPanel("group"); setCtx(null); }}>∑ Agrupar por {ctx.col}</button>
          <button style={ctxBtn} onClick={() => { togglePin(ctx.col); setCtx(null); }}>📌 {pinnedCols.includes(ctx.col) ? "Desafixar" : "Fixar"} coluna</button>
          <button style={ctxBtn} onClick={() => { toggleHide(ctx.col); setCtx(null); }}>👁 Ocultar coluna</button>

          {editable && !readOnlyReason && hasPk && !ctx.isNewRow && (
            <>
              <div style={ctxSep} />
              <button style={ctxBtn} onClick={() => { setEditingCell({ rowIndex: ctx.rowIndex, col: ctx.col }); setCtx(null); }}>
                ✏ Editar célula
              </button>
              <button style={ctxBtn} onClick={() => { stageCellEdit(ctx.rowIndex, ctx.col, null); setCtx(null); }}>
                ∅ Definir como NULL
              </button>
              {stagedEdits[ctx.rowIndex] && ctx.col in stagedEdits[ctx.rowIndex] && (
                <button style={ctxBtn} onClick={() => { stageCellEdit(ctx.rowIndex, ctx.col, rows[ctx.rowIndex]?.[ctx.col]); setCtx(null); }}>
                  ↶ Reverter célula
                </button>
              )}
              <button style={{ ...ctxBtn, color: theme.danger }} onClick={() => {
                setStagedDeletes(prev => { const n = new Set(prev); n.add(ctx.rowIndex); return n; });
                setCtx(null);
              }}>
                🗑 Marcar linha para exclusão
              </button>
            </>
          )}
        </div>
      )}

      {/* SQL Script Preview Modal (CloudBeaver "Preview Changes") */}
      {scriptPreview && (
        <div
          onClick={() => setScriptPreview(null)}
          style={{
            position: "fixed", inset: 0, background: "rgba(15,23,42,0.45)",
            display: "flex", alignItems: "center", justifyContent: "center", zIndex: 1200,
          }}
        >
          <div onClick={e => e.stopPropagation()} style={{ background: "#fff", borderRadius: 10, width: 640, maxWidth: "94vw", overflow: "hidden", boxShadow: "0 20px 50px rgba(15,23,42,0.25)" }}>
            <div style={{ padding: "12px 16px", borderBottom: `1px solid ${theme.border}`, background: "#f5f5f7", display: "flex", alignItems: "center" }}>
              <span style={{ fontWeight: 700, fontSize: 14, flex: 1 }}>Script SQL das Alterações ({scriptPreview.length})</span>
              <button onClick={() => setScriptPreview(null)} style={{ border: "none", background: "none", cursor: "pointer", fontSize: 15, color: theme.muted }}>✕</button>
            </div>
            <pre style={{
              margin: 0, padding: 16, maxHeight: 360, overflow: "auto", background: "#1d1d1f", color: "#e5e5ea",
              fontSize: 12, fontFamily: "ui-monospace, Menlo, Consolas, monospace", lineHeight: 1.55,
            }}>
              {scriptPreview.join("\n")}
            </pre>
            <div style={{ padding: "10px 16px", borderTop: `1px solid ${theme.border}`, background: "#f5f5f7", display: "flex", justifyContent: "flex-end", gap: 8 }}>
              <Btn variant="ghost" onClick={() => { navigator.clipboard?.writeText(scriptPreview.join("\n")); showToast("Script copiado."); }}>
                Copiar SQL
              </Btn>
              <Btn variant="ghost" onClick={() => setScriptPreview(null)}>Fechar</Btn>
              <Btn onClick={() => commitStaged(false)} disabled={saving} style={{ background: theme.ok }}>
                {saving ? "Aplicando…" : "Executar e Salvar"}
              </Btn>
            </div>
          </div>
        </div>
      )}

      {/* Export Modal */}
      {showExport && (
        <ExportModal
          columns={visibleColumns}
          allRows={displayRows.map(d => d.row)}
          selectedRows={selectedRowsData}
          dbType={dbType}
          schema={schema}
          table={table}
          onClose={() => setShowExport(false)}
        />
      )}
    </div>
  );
}

/** Lightweight zero-dependency SVG chart for CloudBeaver Chart presentation. */
function SimpleChart(props: { type: "bar" | "line" | "pie"; data: { label: string; value: number }[] }) {
  const { type, data } = props;
  if (data.length === 0) return <div style={{ color: theme.muted, fontSize: 12 }}>Sem dados para o gráfico.</div>;

  const width = 680;
  const height = 280;
  const maxVal = Math.max(...data.map(d => Math.abs(d.value)), 1);

  if (type === "pie") {
    const total = data.reduce((s, d) => s + Math.max(0, d.value), 0) || 1;
    let angle = 0;
    const cx = 140, cy = 140, r = 110;
    const slices = data.slice(0, 12).map((d, i) => {
      const frac = Math.max(0, d.value) / total;
      const start = angle;
      const end = angle + frac * Math.PI * 2;
      angle = end;
      const x1 = cx + r * Math.cos(start);
      const y1 = cy + r * Math.sin(start);
      const x2 = cx + r * Math.cos(end);
      const y2 = cy + r * Math.sin(end);
      const large = frac > 0.5 ? 1 : 0;
      const path = frac >= 0.999
        ? `M ${cx} ${cy - r} A ${r} ${r} 0 1 1 ${cx - 0.01} ${cy - r} Z`
        : `M ${cx} ${cy} L ${x1} ${y1} A ${r} ${r} 0 ${large} 1 ${x2} ${y2} Z`;
      return { path, color: CHART_COLORS[i % CHART_COLORS.length], label: d.label, value: d.value, pct: (frac * 100).toFixed(1) };
    });
    return (
      <div style={{ display: "flex", gap: 20, alignItems: "center", flexWrap: "wrap" }}>
        <svg width={280} height={280}>
          {slices.map((s, i) => <path key={i} d={s.path} fill={s.color} stroke="#fff" strokeWidth={1.5}><title>{s.label}: {s.value} ({s.pct}%)</title></path>)}
        </svg>
        <div style={{ display: "flex", flexDirection: "column", gap: 4, fontSize: 12 }}>
          {slices.map((s, i) => (
            <div key={i} style={{ display: "flex", alignItems: "center", gap: 6 }}>
              <span style={{ width: 10, height: 10, borderRadius: 2, background: s.color, display: "inline-block" }} />
              <span>{s.label.slice(0, 28)}</span>
              <span style={{ color: theme.muted, fontFamily: "monospace" }}>({s.value} · {s.pct}%)</span>
            </div>
          ))}
        </div>
      </div>
    );
  }

  const padL = 54, padB = 46, padT = 16, padR = 16;
  const plotW = width - padL - padR;
  const plotH = height - padT - padB;
  const step = plotW / Math.max(data.length, 1);

  return (
    <svg width="100%" viewBox={`0 0 ${width} ${height}`} style={{ maxWidth: 820, background: "#f5f5f7", border: `1px solid ${theme.border}`, borderRadius: 8 }}>
      <line x1={padL} y1={padT + plotH} x2={width - padR} y2={padT + plotH} stroke="#a1a1a6" />
      <line x1={padL} y1={padT} x2={padL} y2={padT + plotH} stroke="#a1a1a6" />
      <text x={padL - 6} y={padT + 8} textAnchor="end" fontSize={10} fill="#6e6e73">{maxVal}</text>
      <text x={padL - 6} y={padT + plotH} textAnchor="end" fontSize={10} fill="#6e6e73">0</text>
      {type === "bar" ? (
        data.map((d, i) => {
          const h = (Math.max(0, d.value) / maxVal) * plotH;
          const x = padL + i * step + step * 0.15;
          const bw = Math.max(4, step * 0.7);
          const y = padT + plotH - h;
          return (
            <g key={i}>
              <rect x={x} y={y} width={bw} height={h} fill={CHART_COLORS[i % CHART_COLORS.length]} rx={2}>
                <title>{d.label}: {d.value}</title>
              </rect>
              {data.length <= 16 && (
                <text x={x + bw / 2} y={padT + plotH + 14} textAnchor="middle" fontSize={9} fill="#6e6e73">
                  {d.label.slice(0, 10)}
                </text>
              )}
            </g>
          );
        })
      ) : (
        <>
          <polyline
            fill="none"
            stroke="#007aff"
            strokeWidth={2}
            points={data.map((d, i) => `${padL + i * step + step / 2},${padT + plotH - (Math.max(0, d.value) / maxVal) * plotH}`).join(" ")}
          />
          {data.map((d, i) => {
            const cx = padL + i * step + step / 2;
            const cy = padT + plotH - (Math.max(0, d.value) / maxVal) * plotH;
            return (
              <g key={i}>
                <circle cx={cx} cy={cy} r={3.5} fill="#007aff"><title>{d.label}: {d.value}</title></circle>
                {data.length <= 16 && (
                  <text x={cx} y={padT + plotH + 14} textAnchor="middle" fontSize={9} fill="#6e6e73">
                    {d.label.slice(0, 10)}
                  </text>
                )}
              </g>
            );
          })}
        </>
      )}
    </svg>
  );
}

const thStyle: React.CSSProperties = {
  textAlign: "left", padding: "5px 8px", borderBottom: `1px solid ${theme.borderStrong}`,
  borderRight: `1px solid ${theme.border}`, background: "#f5f5f7", position: "sticky",
  top: 0, zIndex: 2, fontWeight: 600, color: theme.text, whiteSpace: "nowrap",
  overflow: "hidden", textOverflow: "ellipsis",
};

const tdStyle: React.CSSProperties = {
  padding: "4px 8px", borderBottom: `1px solid ${theme.border}`,
  borderRight: `1px solid #f5f5f7`, color: theme.text,
  overflow: "hidden", textOverflow: "ellipsis", whiteSpace: "nowrap",
};

const cellInputStyle: React.CSSProperties = {
  width: "100%", boxSizing: "border-box", fontSize: 11, fontFamily: "ui-monospace, Menlo, Consolas, monospace",
  padding: "2px 4px", border: `1px solid ${theme.accent}`, borderRadius: 3, outline: "none", background: "#fff",
};

const barBtn: React.CSSProperties = {
  fontSize: 11, padding: "4px 8px", borderRadius: 5, border: `1px solid ${theme.borderStrong}`,
  background: "#fff", color: theme.text, cursor: "pointer", fontWeight: 500,
};

const barBtnPrimary: React.CSSProperties = {
  ...barBtn, background: theme.accent, color: "#fff", borderColor: "transparent", fontWeight: 600,
};

const barBtnActive: React.CSSProperties = {
  ...barBtn, background: theme.accentSoft, color: theme.accent, borderColor: theme.accent, fontWeight: 600,
};

const selectSm: React.CSSProperties = {
  fontSize: 11, padding: "3px 6px", borderRadius: 5, border: `1px solid ${theme.borderStrong}`, background: "#fff",
};

const ctxBtn: React.CSSProperties = {
  display: "block", width: "100%", textAlign: "left", background: "transparent",
  border: "none", padding: "5px 12px", cursor: "pointer", fontSize: 12, color: theme.text,
};

const ctxSep: React.CSSProperties = {
  borderTop: `1px solid ${theme.border}`, margin: "4px 0",
};
