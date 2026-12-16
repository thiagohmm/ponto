import { useEffect, useRef } from "react";
import { apiCompletion } from "../api";
import type { CompletionItem } from "../api";
import type { Suggestion, SuggestionKind } from "../utils/sqlCompletion";
import { theme } from "../ui";

/** Cache TTL for metadata suggestions (same idea as the backend snapshot cache). */
const CACHE_TTL_MS = 60_000;
const CACHE_MAX = 200;

interface CacheEntry {
  at: number;
  tables: CompletionItem[];
  columns: CompletionItem[];
}

const cache = new Map<string, CacheEntry>();
const inflight = new Map<string, Promise<CacheEntry>>();

function cacheGet(key: string): CacheEntry | undefined {
  const hit = cache.get(key);
  if (!hit) return undefined;
  if (Date.now() - hit.at > CACHE_TTL_MS) {
    cache.delete(key);
    return undefined;
  }
  return hit;
}

function cacheSet(key: string, entry: CacheEntry) {
  if (cache.size >= CACHE_MAX) {
    // Drop the oldest entry (insertion order ≈ time order).
    const oldest = cache.keys().next().value;
    if (oldest !== undefined) cache.delete(oldest);
  }
  cache.set(key, entry);
}

/** Drops every cached suggestion (used by the "Atualizar objetos" button / after DDL). */
export function clearCompletionCache() {
  cache.clear();
  inflight.clear();
}

export interface CompletionParams {
  connectionId: string;
  prefix: string;
  table?: string | null;
  schema?: string | null;
}

/** Fetches tables/columns for the popup, with caching and in-flight dedupe. */
export async function fetchCompletion(params: CompletionParams): Promise<{ tables: CompletionItem[]; columns: CompletionItem[] }> {
  const key = `${params.connectionId}|${params.prefix.toLowerCase()}|${params.schema ?? ""}|${params.table ?? ""}`;
  const hit = cacheGet(key);
  if (hit) return hit;
  const pending = inflight.get(key);
  if (pending) return pending;

  const request = apiCompletion({ ...params, limit: 60 })
    .then(res => {
      const entry: CacheEntry = { at: Date.now(), tables: res.tables ?? [], columns: res.columns ?? [] };
      cacheSet(key, entry);
      return entry;
    })
    .finally(() => inflight.delete(key));

  inflight.set(key, request);
  return request;
}

const KIND_ICON: Record<SuggestionKind, string> = {
  keyword: "◆",
  function: "ƒ",
  table: "▤",
  column: "❙",
  snippet: "✂",
};

const KIND_COLOR: Record<SuggestionKind, string> = {
  keyword: theme.muted,
  function: "#7c3aed",
  table: theme.accent,
  column: theme.ok,
  snippet: theme.warn,
};

export interface PopupPosition {
  top: number;
  left: number;
  /** True when the popup must be rendered above the caret. */
  above: boolean;
}

export interface SqlAutocompleteProps {
  items: Suggestion[];
  index: number;
  position: PopupPosition;
  onHover: (index: number) => void;
  onPick: (item: Suggestion) => void;
}

/** Caret-anchored suggestion list (fixed positioning so no parent clips it). */
export function SqlAutocomplete(props: SqlAutocompleteProps) {
  const { items, index, position, onHover, onPick } = props;
  const listRef = useRef<HTMLDivElement>(null);
  const activeRef = useRef<HTMLButtonElement>(null);

  useEffect(() => {
    activeRef.current?.scrollIntoView({ block: "nearest" });
  }, [index, items]);

  const width = 340;
  const maxHeight = 260;

  return (
    <div
      style={{
        position: "fixed",
        left: Math.max(8, Math.min(position.left, window.innerWidth - width - 8)),
        top: position.top,
        transform: position.above ? "translateY(-100%)" : "translateY(6px)",
        width,
        zIndex: 1600,
        background: "#fff",
        border: `1px solid ${theme.borderStrong}`,
        borderRadius: 10,
        boxShadow: "0 16px 40px rgba(15,23,42,0.24)",
        display: "flex",
        flexDirection: "column",
        overflow: "hidden",
        fontSize: 12,
      }}
      role="listbox"
      aria-label="Sugestões de SQL"
    >
      <div style={{
        padding: "4px 10px", borderBottom: `1px solid ${theme.border}`, background: "#f5f5f7",
        color: theme.muted, fontSize: 10.5, letterSpacing: 0.3, flexShrink: 0,
        display: "flex", gap: 8, alignItems: "center",
      }}>
        <span>Sugestões</span>
        <span style={{ marginLeft: "auto" }}>↑↓ navegar · Tab/Enter aceitar · Esc fechar</span>
      </div>
      <div className="ds-scroll" ref={listRef} style={{ maxHeight, overflowY: "auto", padding: 4 }}>
        {items.length === 0 && (
          <div style={{ padding: "8px 10px", color: theme.muted, fontSize: 11 }}>Nenhuma sugestão.</div>
        )}
        {items.map((item, i) => (
          <button
            key={`${item.kind}:${item.label}:${i}`}
            ref={i === index ? activeRef : undefined}
            role="option"
            aria-selected={i === index}
            onMouseEnter={() => onHover(i)}
            onMouseDown={e => { e.preventDefault(); onPick(item); }}
            style={{
              display: "flex", alignItems: "center", gap: 8, width: "100%", textAlign: "left",
              border: "none", cursor: "pointer", padding: "5px 8px", borderRadius: 6,
              background: i === index ? theme.accentSoft : "transparent",
              color: theme.text,
            }}
          >
            <span style={{ width: 14, textAlign: "center", color: KIND_COLOR[item.kind], fontSize: 11 }}>
              {KIND_ICON[item.kind]}
            </span>
            <span style={{
              flex: 1, minWidth: 0, overflow: "hidden", textOverflow: "ellipsis", whiteSpace: "nowrap",
              fontFamily: "ui-monospace, Menlo, Consolas, monospace", fontWeight: i === index ? 700 : 500,
            }}>
              {item.label}
            </span>
            {item.detail && (
              <span style={{ fontSize: 10, color: theme.muted, whiteSpace: "nowrap", flexShrink: 0 }}>
                {item.detail}
              </span>
            )}
          </button>
        ))}
      </div>
    </div>
  );
}