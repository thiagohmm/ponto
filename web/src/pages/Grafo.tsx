// Grafo de conhecimento: canvas próprio com simulação de forças (sem libs).
// Nós coloridos por kind, arestas por relação; pan, zoom, drag de nó, busca,
// foco por ?focus=<key> (chega via central de alertas e busca global).
import { useCallback, useEffect, useMemo, useRef, useState } from "react";
import { useNavigate, useSearchParams } from "react-router-dom";
import { useCompany } from "../Company";
import { api } from "../api";
import {
  GRAPH_KIND_LABELS,
  type GraphEdge,
  type GraphNodeKind,
  type GraphView,
} from "../types";
import {
  ALPHA_DECAY,
  ALPHA_MIN,
  bfsNeighborhood,
  buildSim,
  hitTest,
  tick,
  type SimNode,
} from "./graphLayout";

const LIMITS = [200, 500, 1000];
const ALL_KINDS = GRAPH_KIND_LABELS.map((k) => k.id);
const KIND_COLOR_VAR: Record<GraphNodeKind, string> = {
  note: "--accent",
  card: "--ok",
  ticket: "--warn",
  doc: "--stamp",
  "note-file": "--muted",
  "card-file": "--ink",
  tag: "--warn-ink",
  "doc-tag": "--ok-ink",
};

function routeFor(kind: GraphNodeKind, id: number): string | null {
  switch (kind) {
    case "note": return `/notas/${id}`;
    case "card": return `/kanban?card=${id}`;
    case "ticket": return `/chamados?ticket=${id}`;
    case "doc": return `/documentos?doc=${id}`;
    default: return null;
  }
}

interface DragState {
  mode: "node" | "pan";
  node?: SimNode;
  offX: number;
  offY: number;
  startX: number;
  startY: number;
  panX: number;
  panY: number;
  moved: boolean;
}

export function GrafoPage() {
  const { active } = useCompany();
  const nav = useNavigate();
  const [sp, setSp] = useSearchParams();
  const focusKey = sp.get("focus");

  const [view, setView] = useState<GraphView | null>(null);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState("");
  const [kinds, setKinds] = useState<Set<GraphNodeKind>>(() => new Set(ALL_KINDS));
  const [limit, setLimit] = useState(500);
  const [q, setQ] = useState("");

  const wrapRef = useRef<HTMLDivElement | null>(null);
  const canvasRef = useRef<HTMLCanvasElement | null>(null);
  const simRef = useRef<Map<string, SimNode>>(new Map());
  const edgesRef = useRef<GraphEdge[]>([]);
  const alphaRef = useRef(0);
  const sizeRef = useRef({ w: 800, h: 520 });
  const transformRef = useRef({ x: 0, y: 0, k: 1 });
  const dragRef = useRef<DragState | null>(null);
  const hoverRef = useRef<SimNode | null>(null);
  const reqRef = useRef(0);
  const colorsRef = useRef<{ tema: string | null; vars: Record<string, string> }>({ tema: null, vars: {} });
  const drawRef = useRef<() => void>(() => {});

  const neighborhood = useMemo(
    () => (focusKey && view ? bfsNeighborhood(view.edges, focusKey, 1) : null),
    [focusKey, view],
  );

  // ---- carregamento -------------------------------------------------------
  const kindsKey = ALL_KINDS.filter((k) => kinds.has(k)).join(",");
  useEffect(() => {
    if (!active) return;
    if (!kindsKey) {
      // Invalidate any in-flight request so a stale response cannot repopulate the view.
      ++reqRef.current;
      setLoading(false);
      setView({ nodes: [], edges: [], truncated: false });
      return;
    }
    const seq = ++reqRef.current;
    setLoading(true);
    api.graph(kindsKey.split(","), limit)
      .then((data) => {
        if (seq !== reqRef.current) return;
        setView(data);
        setError("");
      })
      .catch((e) => {
        if (seq !== reqRef.current) return;
        setError(e instanceof Error ? e.message : "falha ao carregar o grafo");
      })
      .finally(() => {
        if (seq === reqRef.current) setLoading(false);
      });
  }, [kindsKey, limit, active?.id]); // eslint-disable-line react-hooks/exhaustive-deps

  // Reconstrói a simulação quando chegam nós novos.
  useEffect(() => {
    if (!view) return;
    const { w, h } = sizeRef.current;
    simRef.current = buildSim(view.nodes, view.edges, w, h);
    edgesRef.current = view.edges;
    alphaRef.current = 1;
    if (focusKey && !simRef.current.has(focusKey)) setSp({}, { replace: true });
  }, [view]); // eslint-disable-line react-hooks/exhaustive-deps

  // Centraliza a câmera no nó em foco quando ele aparece.
  useEffect(() => {
    if (!focusKey || !view) return;
    const node = simRef.current.get(focusKey);
    if (!node) return;
    const t = transformRef.current;
    const { w, h } = sizeRef.current;
    t.x = w / 2 - node.x * t.k;
    t.y = h / 2 - node.y * t.k;
  }, [focusKey, view]);

  // Canvas acompanha o tamanho do container.
  useEffect(() => {
    const el = wrapRef.current;
    if (!el) return;
    const ro = new ResizeObserver((entries) => {
      const rect = entries[0].contentRect;
      sizeRef.current = { w: Math.max(200, rect.width), h: Math.max(240, rect.height) };
    });
    ro.observe(el);
    return () => ro.disconnect();
  }, []);

  // Zoom com a roda do mouse, ancorado no cursor (listener não-passivo).
  useEffect(() => {
    const canvas = canvasRef.current;
    if (!canvas) return;
    const onWheel = (e: WheelEvent) => {
      e.preventDefault();
      const t = transformRef.current;
      const rect = canvas.getBoundingClientRect();
      const mx = e.clientX - rect.left;
      const my = e.clientY - rect.top;
      const k = Math.min(3, Math.max(0.3, t.k * Math.exp(-e.deltaY * 0.0015)));
      const wx = (mx - t.x) / t.k;
      const wy = (my - t.y) / t.k;
      t.x = mx - wx * k;
      t.y = my - wy * k;
      t.k = k;
    };
    canvas.addEventListener("wheel", onWheel, { passive: false });
    return () => canvas.removeEventListener("wheel", onWheel);
  }, []);

  // ---- desenho -------------------------------------------------------------
  const themeVars = useCallback(() => {
    const tema = document.documentElement.getAttribute("data-tema");
    if (colorsRef.current.tema === tema) return colorsRef.current.vars;
    const cs = getComputedStyle(document.documentElement);
    const vars: Record<string, string> = {};
    for (const name of ["--accent", "--ok", "--warn", "--stamp", "--muted", "--ink", "--warn-ink", "--ok-ink", "--card"]) {
      vars[name] = cs.getPropertyValue(name).trim();
    }
    colorsRef.current = { tema, vars };
    return vars;
  }, []);

  const draw = useCallback(() => {
    const canvas = canvasRef.current;
    if (!canvas) return;
    const ctx = canvas.getContext("2d");
    if (!ctx) return;
    const { w, h } = sizeRef.current;
    const dpr = window.devicePixelRatio || 1;
    if (canvas.width !== Math.round(w * dpr) || canvas.height !== Math.round(h * dpr)) {
      canvas.width = Math.round(w * dpr);
      canvas.height = Math.round(h * dpr);
    }
    ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
    ctx.clearRect(0, 0, w, h);
    const t = transformRef.current;
    ctx.translate(t.x, t.y);
    ctx.scale(t.k, t.k);

    const vars = themeVars();
    const nodes = [...simRef.current.values()];
    const edges = edgesRef.current;
    const query = q.trim().toLowerCase();
    const dimmed = (key: string, label: string) => {
      if (neighborhood && !neighborhood.has(key)) return true;
      if (query && !label.toLowerCase().includes(query)) return true;
      return false;
    };

    // Arestas.
    ctx.lineWidth = 1.2 / t.k;
    for (const e of edges) {
      const s = simRef.current.get(e.source);
      const g = simRef.current.get(e.target);
      if (!s || !g) continue;
      const isDim = dimmed(e.source, s.label) || dimmed(e.target, g.label);
      ctx.globalAlpha = isDim ? 0.08 : 0.4;
      ctx.strokeStyle = vars["--muted"] || "#888";
      ctx.beginPath();
      ctx.moveTo(s.x, s.y);
      ctx.lineTo(g.x, g.y);
      ctx.stroke();
    }

    // Nós + rótulos.
    ctx.textAlign = "center";
    ctx.textBaseline = "top";
    ctx.font = `${11 / Math.max(0.6, t.k)}px -apple-system, BlinkMacSystemFont, "SF Pro Text", sans-serif`;
    for (const n of nodes) {
      const isDim = dimmed(n.key, n.label);
      ctx.globalAlpha = isDim ? 0.15 : 1;
      ctx.beginPath();
      ctx.arc(n.x, n.y, n.r, 0, Math.PI * 2);
      ctx.fillStyle = vars[KIND_COLOR_VAR[n.kind as GraphNodeKind]] || vars["--muted"] || "#888";
      ctx.fill();
      ctx.lineWidth = 1.5 / t.k;
      ctx.strokeStyle = vars["--card"] || "#fff";
      ctx.stroke();
      const showLabel =
        !isDim && (n.degree >= 3 || hoverRef.current?.key === n.key || n.key === focusKey || t.k > 1.5 || (query && n.label.toLowerCase().includes(query)));
      if (showLabel) {
        ctx.fillStyle = vars["--ink"] || "#000";
        const label = n.label.length > 24 ? n.label.slice(0, 23) + "…" : n.label;
        ctx.fillText(label, n.x, n.y + n.r + 3 / t.k);
      }
    }
    ctx.globalAlpha = 1;
  }, [neighborhood, q, focusKey, themeVars]);

  drawRef.current = draw;

  // Loop de animação: esfria até ALPHA_MIN, desenha sempre.
  useEffect(() => {
    let raf = 0;
    const loop = () => {
      const { w, h } = sizeRef.current;
      if (alphaRef.current > ALPHA_MIN) {
        tick(simRef.current, edgesRef.current, alphaRef.current, w, h);
        alphaRef.current *= ALPHA_DECAY;
      }
      drawRef.current();
      raf = requestAnimationFrame(loop);
    };
    raf = requestAnimationFrame(loop);
    return () => cancelAnimationFrame(raf);
  }, []);

  // ---- interação -----------------------------------------------------------
  const toWorld = (e: { clientX: number; clientY: number }) => {
    const canvas = canvasRef.current!;
    const rect = canvas.getBoundingClientRect();
    const t = transformRef.current;
    return { x: (e.clientX - rect.left - t.x) / t.k, y: (e.clientY - rect.top - t.y) / t.k };
  };

  const onPointerDown = (e: React.PointerEvent<HTMLCanvasElement>) => {
    canvasRef.current?.setPointerCapture(e.pointerId);
    const { x, y } = toWorld(e);
    const node = hitTest([...simRef.current.values()], x, y);
    const t = transformRef.current;
    if (node) {
      node.fixed = true;
      dragRef.current = { mode: "node", node, offX: node.x - x, offY: node.y - y, startX: e.clientX, startY: e.clientY, panX: t.x, panY: t.y, moved: false };
    } else {
      dragRef.current = { mode: "pan", offX: 0, offY: 0, startX: e.clientX, startY: e.clientY, panX: t.x, panY: t.y, moved: false };
    }
  };

  const onPointerMove = (e: React.PointerEvent<HTMLCanvasElement>) => {
    const drag = dragRef.current;
    const canvas = canvasRef.current;
    if (!canvas) return;
    if (!drag) {
      // hover
      const { x, y } = toWorld(e);
      const node = hitTest([...simRef.current.values()], x, y);
      hoverRef.current = node;
      canvas.style.cursor = node ? "pointer" : "grab";
      return;
    }
    if (Math.abs(e.clientX - drag.startX) + Math.abs(e.clientY - drag.startY) > 3) drag.moved = true;
    if (drag.mode === "node" && drag.node) {
      const { x, y } = toWorld(e);
      drag.node.x = x + drag.offX;
      drag.node.y = y + drag.offY;
      drag.node.vx = 0;
      drag.node.vy = 0;
      alphaRef.current = Math.max(alphaRef.current, 0.3);
    } else {
      const t = transformRef.current;
      t.x = drag.panX + (e.clientX - drag.startX);
      t.y = drag.panY + (e.clientY - drag.startY);
    }
  };

  const onPointerUp = (e: React.PointerEvent<HTMLCanvasElement>) => {
    const drag = dragRef.current;
    dragRef.current = null;
    canvasRef.current?.releasePointerCapture(e.pointerId);
    if (!drag || drag.moved) return;
    if (drag.mode === "node" && drag.node) {
      const route = routeFor(drag.node.kind as GraphNodeKind, drag.node.id);
      if (route) nav(route);
    }
  };

  const toggleKind = (k: GraphNodeKind) => {
    setKinds((prev) => {
      const next = new Set(prev);
      if (next.has(k)) next.delete(k);
      else next.add(k);
      return next;
    });
  };

  const focusLabel = focusKey && view ? view.nodes.find((n) => n.key === focusKey)?.label ?? focusKey : null;
  const nodeCount = view?.nodes.length ?? 0;
  const edgeCount = view?.edges.length ?? 0;

  return (
    <div className="grafo-page">
      <div className="grafo-toolbar">
        <div className="grafo-kinds" role="group" aria-label="Tipos de nó">
          {GRAPH_KIND_LABELS.map((k) => (
            <label key={k.id} className="grafo-kind">
              <input type="checkbox" checked={kinds.has(k.id)} onChange={() => toggleKind(k.id)} />
              <span className="grafo-kind-dot" style={{ background: `var(${KIND_COLOR_VAR[k.id]})` }} />
              {k.label}
            </label>
          ))}
        </div>
        <div className="grafo-controls">
          <input
            className="grafo-search"
            type="search"
            placeholder="Filtrar por nome…"
            value={q}
            onChange={(e) => setQ(e.target.value)}
            aria-label="Filtrar nós por nome"
          />
          <select value={limit} onChange={(e) => setLimit(Number(e.target.value))} aria-label="Limite de nós">
            {LIMITS.map((l) => <option key={l} value={l}>{l} nós</option>)}
          </select>
        </div>
      </div>

      {view?.truncated && (
        <p className="grafo-warn" role="status">
          Grafo truncado em {nodeCount} nós — refine os filtros ou aumente o limite para ver mais.
        </p>
      )}
      {focusKey && (
        <button type="button" className="grafo-focus-chip" onClick={() => setSp({}, { replace: true })}>
          Foco: {focusLabel} ✕
        </button>
      )}

      <div className="grafo-wrap" ref={wrapRef}>
        <canvas
          ref={canvasRef}
          className="grafo-canvas"
          onPointerDown={onPointerDown}
          onPointerMove={onPointerMove}
          onPointerUp={onPointerUp}
          aria-label="Grafo de conhecimento"
        />
        {loading && <p className="muted grafo-status" role="status">Carregando…</p>}
        {error && <p className="err grafo-status" role="alert">{error}</p>}
        {!loading && !error && view && nodeCount === 0 && (
          <p className="muted grafo-status">
            {kindsKey ? "Nenhum nó para os filtros atuais." : "Selecione ao menos um tipo de nó."}
          </p>
        )}
      </div>
      {view && nodeCount > 0 && (
        <p className="muted grafo-foot">{nodeCount} nós · {edgeCount} arestas — arraste nós e o fundo, use a roda para zoom, clique para abrir.</p>
      )}
    </div>
  );
}