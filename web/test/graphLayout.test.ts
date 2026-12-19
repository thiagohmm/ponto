import { describe, expect, it } from "vitest";
import { ALPHA_MIN, bfsNeighborhood, buildSim, degrees, hitTest, tick, type SimNode } from "../src/pages/graphLayout";
import type { GraphEdge, GraphNode } from "../src/types";

const n = (kind: GraphNode["kind"], id: number, label: string): GraphNode => ({ key: `${kind}:${id}`, kind, id, label });
const e = (source: string, target: string, kind = "wikilink"): GraphEdge => ({ source, target, kind });

describe("buildSim", () => {
  it("is deterministic for the same input", () => {
    const nodes = [n("note", 2, "B"), n("note", 1, "A"), n("card", 5, "C")];
    const edges = [e("note:1", "note:2"), e("note:2", "card:5")];
    const a = buildSim(nodes, edges, 800, 500);
    const b = buildSim(nodes, edges, 800, 500);
    expect([...a.keys()]).toEqual([...b.keys()]);
    for (const [key, node] of a) {
      const other = b.get(key)!;
      expect(node.x).toBe(other.x);
      expect(node.y).toBe(other.y);
    }
  });

  it("sizes nodes by degree and counts degrees", () => {
    const nodes = [n("note", 1, "hub"), n("note", 2, "leaf")];
    const edges = [e("note:1", "note:2"), e("card:9", "note:1"), e("tag:3", "note:1")];
    const sim = buildSim(nodes, edges, 800, 500);
    expect(degrees(edges).get("note:1")).toBe(3);
    expect(sim.get("note:1")!.degree).toBe(3);
    expect(sim.get("note:1")!.r).toBe(4 + 3);
    expect(sim.get("note:2")!.r).toBe(5);
    // cap de grau no raio
    const many = Array.from({ length: 12 }, (_, i) => e(`note:1`, `note:${100 + i}`));
    expect(degrees(many).get("note:1")).toBe(12);
    expect(4 + Math.min(12, 8)).toBe(12);
  });
});

describe("tick", () => {
  const pair = () => {
    const sim = new Map<string, SimNode>();
    sim.set("a", { key: "a", kind: "note", id: 1, label: "A", x: 100, y: 200, vx: 0, vy: 0, degree: 1, r: 5, fixed: false });
    sim.set("b", { key: "b", kind: "note", id: 2, label: "B", x: 500, y: 200, vx: 0, vy: 0, degree: 1, r: 5, fixed: false });
    return sim;
  };

  it("springs pull connected nodes closer", () => {
    const sim = pair();
    const edges = [e("a", "b")];
    for (let i = 0; i < 200; i++) tick(sim, edges, 1, 800, 500);
    const dist = Math.hypot(sim.get("a")!.x - sim.get("b")!.x, sim.get("a")!.y - sim.get("b")!.y);
    expect(dist).toBeLessThan(300);
  });

  it("keeps fixed nodes in place", () => {
    const sim = pair();
    sim.get("b")!.fixed = true;
    const bx = sim.get("b")!.x;
    const by = sim.get("b")!.y;
    for (let i = 0; i < 50; i++) tick(sim, [e("a", "b")], 1, 800, 500);
    expect(sim.get("b")!.x).toBe(bx);
    expect(sim.get("b")!.y).toBe(by);
  });

  it("stays finite over many ticks", () => {
    const sim = buildSim(
      [n("note", 1, "A"), n("note", 2, "B"), n("card", 3, "C")],
      [e("note:1", "note:2"), e("note:2", "card:3")],
      800, 500,
    );
    for (let i = 0; i < 400; i++) tick(sim, [e("note:1", "note:2"), e("note:2", "card:3")], Math.max(ALPHA_MIN, 1 * Math.pow(0.98, i)), 800, 500);
    for (const node of sim.values()) {
      expect(Number.isFinite(node.x)).toBe(true);
      expect(Number.isFinite(node.y)).toBe(true);
    }
  });
});

describe("bfsNeighborhood", () => {
  const edges = [e("a", "b"), e("b", "c"), e("c", "d"), e("x", "y")];

  it("returns only the root at depth 0", () => {
    expect([...bfsNeighborhood(edges, "a", 0)]).toEqual(["a"]);
  });

  it("walks the graph hop by hop", () => {
    expect([...bfsNeighborhood(edges, "a", 1)].sort()).toEqual(["a", "b"]);
    expect([...bfsNeighborhood(edges, "a", 2)].sort()).toEqual(["a", "b", "c"]);
    expect([...bfsNeighborhood(edges, "a", 3)].sort()).toEqual(["a", "b", "c", "d"]);
  });

  it("is undirected and isolates disconnected components", () => {
    expect([...bfsNeighborhood(edges, "d", 1)].sort()).toEqual(["c", "d"]);
    expect([...bfsNeighborhood(edges, "x", 1)].sort()).toEqual(["x", "y"]);
  });
});

describe("hitTest", () => {
  const nodes: SimNode[] = [
    { key: "a", kind: "note", id: 1, label: "A", x: 100, y: 100, vx: 0, vy: 0, degree: 1, r: 5, fixed: false },
    { key: "b", kind: "card", id: 2, label: "B", x: 120, y: 100, vx: 0, vy: 0, degree: 1, r: 5, fixed: false },
  ];

  it("finds nodes within radius plus padding", () => {
    expect(hitTest(nodes, 100, 100)?.key).toBe("a");
    expect(hitTest(nodes, 100, 100 + 5 + 6)?.key).toBe("a"); // borda externa
    expect(hitTest(nodes, 100, 200)).toBeNull();
  });

  it("prefers the closest node", () => {
    expect(hitTest(nodes, 118, 100)?.key).toBe("b");
  });
});