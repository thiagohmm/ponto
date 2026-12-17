import { useCallback, useEffect, useMemo, useRef, useState } from "react";
import { useNavigate } from "react-router-dom";
import { api } from "../api";
import { noteMatches } from "../pages/noteSearch";
import type {
  SearchHit,
  SearchHitKind,
  Snippet,
  SqlClientConnection,
} from "../types";

/** Domains the overlay can navigate to — selecting them routes; others show a hint. */
export const NAVIGABLE_KINDS = new Set<SearchHitKind>(["note", "ticket", "card", "document", "entry"]);

/** Human labels per kind, used by the overlay result rows. */
export const KIND_LABEL: Record<SearchHitKind, string> = {
  note: "Nota",
  ticket: "Chamado",
  card: "Cartão",
  document: "Documento",
  entry: "Registro",
  connection: "Conexão",
  http: "HTTP",
  snippet: "Snippet",
};

/** Every searchable field of a connection, flattened for client-side matching. Passwords excluded. */
export function connectionHaystack(c: SqlClientConnection): string {
  return [c.name, c.type, c.host, String(c.port), c.database, c.user, c.environment, c.jdbcUrl]
    .filter((v) => v != null && v !== "")
    .join(" ");
}

/** Snippet haystack: label + sql, so typing either opens the right template. */
export function snippetHaystack(s: Snippet): string {
  return [s.label, s.sql].join(" ");
}

export function buildConnectionHits(conns: SqlClientConnection[], query: string): SearchHit[] {
  if (!query.trim()) return [];
  return conns
    .filter((c) => noteMatches(query, connectionHaystack(c)))
    .map((c) => ({
      kind: "connection",
      id: c.id,
      title: c.name || c.host,
      subtitle: [c.type, c.host, c.database, c.environment].filter((v) => v != null && v !== "").join(" · "),
      route: `connection:${c.id}`,
    }));
}

export function buildSnippetHits(snippets: Snippet[], query: string, limit = 8): SearchHit[] {
  // Empty query: surface the templates so they are browsable on open; otherwise
  // filter by the terms and cap the list.
  const list = query.trim() ? snippets.filter((s) => noteMatches(query, snippetHaystack(s))) : snippets;
  return list.slice(0, limit).map((s) => ({
      kind: "snippet",
      id: s.label,
      title: s.label,
      subtitle: previewSql(s.sql),
      route: `snippet:${s.label}`,
    }));
}

/** HTTP hits: one per request of the collection (name + method + url matched). */
export function buildHttpHits(httpClient: unknown, query: string): SearchHit[] {
  if (!query.trim() || httpClient == null) return [];
  try {
    const data = (typeof httpClient === "string" ? JSON.parse(httpClient) : httpClient) as {
      items?: unknown[];
    };
    const items = Array.isArray(data?.items) ? data.items : [];
    const hits: SearchHit[] = [];
    for (const raw of items) {
      const item = raw as { id?: string; name?: string; method?: string; url?: string };
      const haystack = [item.name, item.method, item.url].filter((v) => v != null && v !== "").join(" ");
      if (!noteMatches(query, haystack)) continue;
      hits.push({
        kind: "http",
        id: item.id ?? haystack,
        title: item.name || item.url || "(sem nome)",
        subtitle: [item.method, item.url].filter((v) => v != null && v !== "").join(" · "),
        route: "http",
      });
    }
    return hits;
  } catch {
    return [];
  }
}

function previewSql(sql: string): string {
  const line = sql.split("\n").find((l) => l.trim());
  return (line ?? sql).slice(0, 70);
}

type Group = { kind: SearchHitKind; label: string; hits: SearchHit[] };

/** Server hits (note/ticket/card/document/entry) first, then connections, HTTP, snippets — each group non-empty only. */
export function groupSearch(hits: SearchHit[]): Group[] {
  const byKind = new Map<SearchHitKind, SearchHit[]>();
  for (const h of hits) {
    const list = byKind.get(h.kind) ?? [];
    list.push(h);
    byKind.set(h.kind, list);
  }
  const order: SearchHitKind[] = ["note", "ticket", "card", "document", "entry", "connection", "http", "snippet"];
  return order
    .filter((k) => byKind.get(k)?.length)
    .map((k) => ({ kind: k, label: KIND_LABEL[k], hits: byKind.get(k)! }));
}

export type GlobalSearchState = {
  open: boolean;
  query: string;
  loading: boolean;
  error: string | null;
  groups: Group[];
  localStatus: string | null;
};

type StableData = {
  snippets: Snippet[];
  connections: SqlClientConnection[];
  httpClient: unknown;
};

/**
 * Global search: the `Cmd/Ctrl+K` trigger, the debounced query, the fetch (server
 * hits + a one-shot snippets/connections/http), the client-side matching for the
 * opaque domains, and navigation on selection.
 */
export function useGlobalSearch() {
  const nav = useNavigate();
  const [open, setOpen] = useState(false);
  const [query, setQueryState] = useState("");
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [localStatus, setStatus] = useState<string | null>(null);
  const [stale, setStale] = useState<StableData>({ snippets: [], connections: [], httpClient: {} });
  const [serverHits, setServerHits] = useState<SearchHit[]>([]);
  const inputRef = useRef<HTMLInputElement>(null);
  const debounceRef = useRef<ReturnType<typeof setTimeout> | null>(null);
  const controllerRef = useRef<AbortController | null>(null);

  const loadStable = useCallback(async () => {
    const [snips, conns, http] = await Promise.allSettled([
      api.snippets(),
      api.getConnectionsBlob(),
      api.httpClientCollection(),
    ]);
    setStale({
      snippets: snips.status === "fulfilled" ? snips.value.snippets : [],
      connections: conns.status === "fulfilled" ? conns.value.connections : [],
      httpClient: http.status === "fulfilled" ? http.value : {},
    });
    if (snips.status === "rejected" && conns.status === "rejected" && http.status === "rejected") {
      setError("Não foi possível carregar as fontes locais.");
    }
  }, []);

  const setQuery = useCallback(
    (q: string) => {
      setQueryState(q);
      if (debounceRef.current) clearTimeout(debounceRef.current);
      if (controllerRef.current) controllerRef.current.abort();
      setStatus(null);
      if (!q.trim()) {
        // Empty query: no server fetch — just keep the SQL templates browsable.
        setServerHits([]);
        setLoading(false);
        return;
      }
      setLoading(true);
      const t = setTimeout(() => {
        const controller = new AbortController();
        controllerRef.current = controller;
        api.search(q)
          .then((res) => {
            if (controller.signal.aborted) return;
            setServerHits(res.hits ?? []);
            setError(null);
          })
          .catch((e: unknown) => {
            if (controller.signal.aborted) return;
            setError(e instanceof Error ? e.message : "erro na busca");
          })
          .finally(() => setLoading(false));
      }, 150);
      debounceRef.current = t;
    },
    [],
  );

  const reset = useCallback(() => {
    if (debounceRef.current) clearTimeout(debounceRef.current);
    if (controllerRef.current) controllerRef.current.abort();
    setQueryState("");
    setServerHits([]);
    setLoading(false);
    setStatus(null);
    setError(null);
  }, []);

  const openSearch = useCallback(() => {
    void loadStable();
    setOpen(true);
  }, [loadStable]);

  const closeSearch = useCallback(() => {
    setOpen(false);
    reset();
  }, [reset]);

  /** Navigate for domain data; for opaque domains, surface a hint instead of navigating. */
  const onSelect = useCallback(
    (hit: SearchHit) => {
      if (NAVIGABLE_KINDS.has(hit.kind)) {
        nav(hit.route);
        closeSearch();
      } else {
        setStatus(`disponível no cliente local`);
      }
    },
    [nav, closeSearch],
  );

  useEffect(() => {
    if (!open) return;
    const previous = document.activeElement instanceof HTMLElement ? document.activeElement : null;
    const onKey = (e: KeyboardEvent) => {
      if (e.key === "Escape") {
        e.preventDefault();
        closeSearch();
      }
    };
    inputRef.current?.focus();
    window.addEventListener("keydown", onKey);
    return () => {
      window.removeEventListener("keydown", onKey);
      previous?.focus();
    };
  }, [open, closeSearch]);

  useEffect(() => () => {
    if (debounceRef.current) clearTimeout(debounceRef.current);
    if (controllerRef.current) controllerRef.current.abort();
  }, []);

  // Local hits are derived from the *current* query and the stable sources, so
  // typing before loadStable() finishes does not lose connection/http/snippet
  // results: when `stale` arrives, the memo recomputes and the rows appear
  // without the user retyping.
  const localHits = useMemo<SearchHit[]>(
    () => query.trim()
      ? [
          ...buildConnectionHits(stale.connections, query),
          ...buildHttpHits(stale.httpClient, query),
          ...buildSnippetHits(stale.snippets, query),
        ]
      : [],
    [query, stale],
  );
  const hits = useMemo(() => [...serverHits, ...localHits], [serverHits, localHits]);

  // On an empty query the opaque domains (connections/http) have nothing to match
  // against, so surface the SQL templates for browsing.
  const groups = useMemo(
    () => (query.trim() || hits.length)
      ? groupSearch(hits)
      : groupSearch(buildSnippetHits(stale.snippets, "")),
    [query, hits, stale.snippets],
  );

  const state: GlobalSearchState = {
    open,
    query,
    loading,
    error,
    groups,
    localStatus,
  };

  return {
    state,
    inputRef,
    openSearch,
    closeSearch,
    setQuery,
    onSelect,
  };
}
