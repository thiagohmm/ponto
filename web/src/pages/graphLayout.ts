// Simulação do grafo de conhecimento: init determinístico em círculo agrupado
// por kind, repulsão par a par, molas nas arestas e gravidade ao centro.
// Sem dependências novas — só matemática; o canvas desenha o resultado.
import type { GraphEdge, GraphNode } from "../types";

export interface SimNode {
  key: string;
  kind: string;
  id: number;
  label: string;
  x: number;
  y: number;
  vx: number;
  vy: number;
  degree: number;
  r: number;
  /** nó arrastado fica fixo onde o usuário o deixou */
  fixed: boolean;
}

/** Ordem dos kinds no init determinístico (mesma da toolbar). */
export const KIND_ORDER = ["note", "card", "ticket", "doc", "note-file", "card-file", "tag", "doc-tag"];

const REPULSION = 1200;
const REPULSION_CUTOFF = 250;
const SPRING_REST = 90;
const SPRING_K = 0.04;
const GRAVITY = 0.02;
const DAMPING = 0.85;
export const ALPHA_DECAY = 0.98;
export const ALPHA_MIN = 0.02;

export function degrees(edges: GraphEdge[]): Map<string, number> {
  const deg = new Map<string, number>();
  for (const e of edges) {
    deg.set(e.source, (deg.get(e.source) ?? 0) + 1);
    deg.set(e.target, (deg.get(e.target) ?? 0) + 1);
  }
  return deg;
}

/**
 * Init determinístico: nós ordenados por (ordem do kind, id) e posicionados em
 * um círculo. Mesma entrada -> mesmo layout, sempre.
 */
export function buildSim(nodes: GraphNode[], edges: GraphEdge[], w: number, h: number): Map<string, SimNode> {
  const deg = degrees(edges);
  const sim = new Map<string, SimNode>();
  const sorted = [...nodes].sort((a, b) => {
    const ka = KIND_ORDER.indexOf(a.kind);
    const kb = KIND_ORDER.indexOf(b.kind);
    if (ka !== kb) return ka - kb;
    return a.id - b.id;
  });
  const n = sorted.length;
  const cx = w / 2;
  const cy = h / 2;
  const radius = Math.max(60, Math.min(w, h) / 2.6);
  sorted.forEach((node, i) => {
    const angle = (i / Math.max(1, n)) * Math.PI * 2 - Math.PI / 2;
    const d = deg.get(node.key) ?? 0;
    sim.set(node.key, {
      key: node.key,
      kind: node.kind,
      id: node.id,
      label: node.label,
      x: cx + Math.cos(angle) * radius,
      y: cy + Math.sin(angle) * radius,
      vx: 0,
      vy: 0,
      degree: d,
      r: 4 + Math.min(d, 8),
      fixed: false,
    });
  });
  return sim;
}

/** Um passo da simulação; chama com alpha decrescente até < ALPHA_MIN. */
export function tick(sim: Map<string, SimNode>, edges: GraphEdge[], alpha: number, w: number, h: number): void {
  const arr = [...sim.values()];
  const n = arr.length;
  // Repulsão par a par com cutoff de distância (O(n²), ok até o limite de 1000 nós).
  for (let i = 0; i < n; i++) {
    const a = arr[i];
    for (let j = i + 1; j < n; j++) {
      const b = arr[j];
      let dx = b.x - a.x;
      let dy = b.y - a.y;
      let d2 = dx * dx + dy * dy;
      if (d2 > REPULSION_CUTOFF * REPULSION_CUTOFF) continue;
      if (d2 < 1) {
        // jitter determinístico para separar nós sobrepostos
        dx = (((i * 31 + j * 17) % 7) - 3) / 4 || 0.25;
        dy = (((i * 13 + j * 29) % 7) - 3) / 4 || -0.25;
        d2 = dx * dx + dy * dy;
      }
      const d = Math.sqrt(d2);
      const f = REPULSION / d2;
      const fx = (dx / d) * f;
      const fy = (dy / d) * f;
      a.vx -= fx;
      a.vy -= fy;
      b.vx += fx;
      b.vy += fy;
    }
  }
  // Molas nas arestas.
  for (const e of edges) {
    const s = sim.get(e.source);
    const t = sim.get(e.target);
    if (!s || !t) continue;
    const dx = t.x - s.x;
    const dy = t.y - s.y;
    const d = Math.max(1, Math.sqrt(dx * dx + dy * dy));
    const f = (d - SPRING_REST) * SPRING_K;
    const fx = (dx / d) * f;
    const fy = (dy / d) * f;
    s.vx += fx;
    s.vy += fy;
    t.vx -= fx;
    t.vy -= fy;
  }
  // Gravidade ao centro + integração.
  const cx = w / 2;
  const cy = h / 2;
  for (const node of arr) {
    node.vx += (cx - node.x) * GRAVITY;
    node.vy += (cy - node.y) * GRAVITY;
    if (node.fixed) {
      node.vx = 0;
      node.vy = 0;
      continue;
    }
    node.vx *= DAMPING;
    node.vy *= DAMPING;
    node.x += node.vx * alpha;
    node.y += node.vy * alpha;
  }
}

/** Vizinhos até `depth` arestas de rootKey (inclui a própria raiz). */
export function bfsNeighborhood(edges: GraphEdge[], rootKey: string, depth: number): Set<string> {
  const adj = new Map<string, string[]>();
  for (const e of edges) {
    if (!adj.has(e.source)) adj.set(e.source, []);
    adj.get(e.source)!.push(e.target);
    if (!adj.has(e.target)) adj.set(e.target, []);
    adj.get(e.target)!.push(e.source);
  }
  const seen = new Set<string>([rootKey]);
  let frontier = [rootKey];
  for (let d = 0; d < depth; d++) {
    const next: string[] = [];
    for (const k of frontier) {
      for (const nb of adj.get(k) ?? []) {
        if (!seen.has(nb)) {
          seen.add(nb);
          next.push(nb);
        }
      }
    }
    frontier = next;
  }
  return seen;
}

/** Nó mais próximo do ponto (em coordenadas do mundo) dentro de r + pad. */
export function hitTest(nodes: SimNode[], x: number, y: number, pad = 6): SimNode | null {
  let best: SimNode | null = null;
  let bestD = Infinity;
  for (const n of nodes) {
    const dx = n.x - x;
    const dy = n.y - y;
    const d2 = dx * dx + dy * dy;
    const rr = (n.r + pad) * (n.r + pad);
    if (d2 <= rr && d2 < bestD) {
      best = n;
      bestD = d2;
    }
  }
  return best;
}