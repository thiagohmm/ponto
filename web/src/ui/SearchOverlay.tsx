import { useEffect, useMemo, useRef, useState } from "react";
import { KIND_LABEL, useGlobalSearch } from "./useGlobalSearch";
import type { SearchHit } from "../types";

/**
 * Global search overlay (Ctrl/Cmd+K). The host of every domain the web SPA can
 * navigate to (notes, tickets, cards) plus the opaque, local-client domains
 * (SQL connections, HTTP collection, SQL snippets) — searched and grouped in a
 * single dialog. The overlay mounts in the Shell, always present, outside routes.
 */
export function SearchOverlay() {
  const { state, inputRef, openSearch, closeSearch, setQuery, onSelect } = useGlobalSearch();
  const [active, setActive] = useState(0);
  const activeRef = useRef<HTMLButtonElement | null>(null);

  const flattened = useMemo(
    () =>
      state.groups.reduce<
        { group: { kind: SearchHit["kind"]; label: string }; hit: SearchHit; index: number }[]
      >((out, g) => {
        for (const hit of g.hits) out.push({ group: g, hit, index: out.length });
        return out;
      }, []),
    [state.groups],
  );

  useEffect(() => setActive(0), [state.query, flattened.length]);

  // Keyboard navigation only moves the highlight — keep it visible when the list
  // is longer than the dialog.
  useEffect(() => {
    // jsdom (unit tests) does not implement scrollIntoView.
    activeRef.current?.scrollIntoView?.({ block: "nearest" });
  }, [active]);

  useEffect(() => {
    function onKey(e: KeyboardEvent) {
      if (!state.open) return;
      const target = e.target as HTMLElement;
      const tag = target?.tagName;
      if (tag === "INPUT" || tag === "TEXTAREA" || tag === "SELECT" || target?.isContentEditable) return;
      if (e.key === "ArrowDown") {
        e.preventDefault();
        setActive((a) => Math.min(flattened.length - 1, a + 1));
      } else if (e.key === "ArrowUp") {
        e.preventDefault();
        setActive((a) => Math.max(0, a - 1));
      } else if (e.key === "Enter") {
        e.preventDefault();
        const row = flattened[active];
        if (row) onSelect(row.hit);
      }
    }
    window.addEventListener("keydown", onKey);
    return () => window.removeEventListener("keydown", onKey);
  }, [state.open, flattened, active, onSelect]);

  // Global trigger: Cmd/Ctrl+K opens the overlay anywhere, except while typing.
  useEffect(() => {
    function onTrigger(e: KeyboardEvent) {
      const target = e.target as HTMLElement;
      const tag = target?.tagName;
      const editable =
        tag === "INPUT" || tag === "TEXTAREA" || tag === "SELECT" || target?.isContentEditable;
      if (editable) return;
      if ((e.metaKey || e.ctrlKey) && e.key.toLowerCase() === "k") {
        e.preventDefault();
        openSearch();
      }
    }
    window.addEventListener("keydown", onTrigger);
    return () => window.removeEventListener("keydown", onTrigger);
  }, [openSearch]);

  if (!state.open) return null;

  return (
    <div className="overlay" role="presentation" onClick={closeSearch}>
      <div
        className="dialog search-dialog"
        role="dialog"
        aria-modal="true"
        aria-label="Buscar no Ponto"
        onClick={(e) => e.stopPropagation()}
      >
        <input
          ref={inputRef}
          className="search-input"
          type="text"
          inputMode="text"
          autoFocus
          placeholder="Buscar notas, registros, chamados, cartões, documentos, conexões…"
          value={state.query}
          onChange={(e) => setQuery(e.target.value)}
          onClick={(e) => e.stopPropagation()}
        />

        {state.error && <div className="search-status search-error">{state.error}</div>}
        {state.localStatus && <div className="search-status search-local">{state.localStatus}</div>}

        {state.loading && flattened.length === 0 && (
          <div className="search-status">Carregando…</div>
        )}

        {flattened.length === 0 && !state.loading && !state.error && !state.localStatus && state.query.trim() && (
          <div className="search-status">nenhum resultado</div>
        )}

        <ul className="search-results">
          {flattened.map(({ group, hit, index }, i) => {
            const showLabel = i === 0 || flattened[i - 1].group.kind !== group.kind;
            const focused = index === active;
            return (
              <li key={`${hit.kind}:${hit.id}`}>
                {showLabel && <div className="search-group-label">{group.label}</div>}
                <button
                  ref={index === active ? activeRef : undefined}
                  type="button"
                  className={"search-row" + (focused ? " active" : "")}
                  aria-selected={focused}
                  onClick={() => onSelect(hit)}
                >
                  <span className={"search-badge search-badge-" + hit.kind}>{KIND_LABEL[hit.kind]}</span>
                  <span className="search-title">{hit.title}</span>
                  <span className="search-sub">{hit.subtitle}</span>
                </button>
              </li>
            );
          })}
        </ul>

        <div className="search-foot">
          <span><kbd>↑</kbd>/<kbd>↓</kbd> navegar</span>
          <span><kbd>↵</kbd> abrir</span>
          <span><kbd>Esc</kbd> fechar</span>
          <span className="muted">Cmd/Ctrl+K</span>
        </div>
      </div>
    </div>
  );
}
