import { describe, expect, it } from "vitest";
import {
  buildConnectionHits,
  buildHttpHits,
  buildSnippetHits,
  connectionHaystack,
  groupSearch,
  KIND_LABEL,
  NAVIGABLE_KINDS,
  snippetHaystack,
} from "../src/ui/useGlobalSearch";
import type { Snippet, SqlClientConnection } from "../src/types";

const connections: SqlClientConnection[] = [
  { id: "c1", name: "Homolog Postgres", type: "POSTGRESQL", host: "db.homolog.internal", port: 5432, database: "ponto_h", user: "app", environment: "HOMOLOG" },
  { id: "c2", name: "Prod Oracle", type: "ORACLE", host: "10.0.0.5", port: 1521, database: "PESO", user: "system", environment: "PROD", jdbcUrl: "jdbc:oracle:thin:@10.0.0.5:1521:PESO" },
];

const snippets: Snippet[] = [
  { label: "Consultar jornadas", sql: "SELECT * FROM job WHERE date BETWEEN :a AND :b" },
  { label: "Resumo diário", sql: "SELECT count(*) FROM entry WHERE dia = :dia GROUP BY cracha" },
];

describe("global-search helpers", () => {
  describe("connectionHaystack / snippetHaystack", () => {
    it("flattens connection fields into one searchable string", () => {
      const hay = connectionHaystack(connections[1]);
      expect(hay).toContain("10.0.0.5");
      expect(hay).toContain("oracle");
    });

    it("snippets match on either the label or the sql body", () => {
      expect(snippetHaystack(snippets[0])).toContain("jornadas");
      expect(snippetHaystack(snippets[1])).toContain("count");
    });
  });

  describe("buildConnectionHits", () => {
    it("matches host, is case-insensitive and accent-insensitive", () => {
      expect(buildConnectionHits(connections, "oracle").map((h) => h.id)).toEqual(["c2"]);
      expect(buildConnectionHits(connections, "HOMOLOG").map((h) => h.id)).toEqual(["c1"]);
      expect(buildConnectionHits(connections, "zzznope")).toEqual([]);
    });

    it("skips empty queries", () => {
      expect(buildConnectionHits(connections, "   ")).toEqual([]);
    });

    it("reports an opaque route (no web navigation)", () => {
      const [hit] = buildConnectionHits(connections, "oracle");
      expect(hit.route).toBe("connection:c2");
    });
  });

  describe("buildHttpHits", () => {
    it("returns one hit per matching request (name, method and url all searched)", () => {
      const collection = {
        items: [
          { id: "r1", name: "Buscar usuarios", method: "GET", url: "https://api.exemplo.com/v1/usuarios" },
          { id: "r2", name: "Criar pedido", method: "POST", url: "https://api.exemplo.com/v1/pedidos" },
          { id: "r3", name: "Saude", method: "GET", url: "https://api.exemplo.com/health" },
        ],
      };
      const byUrl = buildHttpHits(collection, "usuarios");
      expect(byUrl).toHaveLength(1);
      expect(byUrl[0].kind).toBe("http");
      expect(byUrl[0].id).toBe("r1");
      expect(byUrl[0].title).toBe("Buscar usuarios");
      expect(byUrl[0].subtitle).toContain("GET");
      expect(byUrl[0].subtitle).toContain("/v1/usuarios");

      expect(buildHttpHits(collection, "metodo POST")).toHaveLength(0); // one term is "metodo"
      expect(buildHttpHits(collection, "POST pedidos").map((h) => h.id)).toEqual(["r2"]);
    });

    it("accepts the collection as a JSON string and tolerates junk", () => {
      const text = JSON.stringify({ items: [{ id: "r1", name: "X", method: "GET", url: "https://y/z" }] });
      expect(buildHttpHits(text, "y")).toHaveLength(1);
      expect(buildHttpHits("{not json", "y")).toEqual([]);
      expect(buildHttpHits({ items: "nope" }, "y")).toEqual([]);
    });

    it("returns nothing when the query is empty or absent", () => {
      expect(buildHttpHits({ items: [{ id: "r1", name: "X", method: "GET", url: "u" }] }, "")).toEqual([]);
      expect(buildHttpHits(undefined, "x")).toEqual([]);
    });
  });

  describe("buildSnippetHits", () => {
    it("filters by terms and caps the list", () => {
      const byLabel = buildSnippetHits(snippets, "jornada");
      expect(byLabel.map((h) => h.id)).toEqual(["Consultar jornadas"]);
      const capped = buildSnippetHits([{ label: "X", sql: "1" }, { label: "Y", sql: "2" }], "", 1);
      expect(capped).toHaveLength(1);
    });

    it("exposes templates for browsing on an empty query", () => {
      expect(buildSnippetHits(snippets, "").map((h) => h.id).sort()).toEqual(["Consultar jornadas", "Resumo diário"]);
    });
  });

  describe("groupSearch", () => {
    it("orders groups by domain and drops empty ones", () => {
      const groups = groupSearch([
        { kind: "snippet", id: "a", title: "A", subtitle: "", route: "snippet:a" },
        { kind: "card", id: 1, title: "C", subtitle: "", route: "kanban?card=1" },
        { kind: "card", id: 2, title: "C2", subtitle: "", route: "kanban?card=2" },
        { kind: "document", id: 4, title: "D", subtitle: "", route: "/documentos?doc=4" },
        { kind: "note", id: 3, title: "N", subtitle: "", route: "/notas/3" },
        { kind: "entry", id: 9, title: "05/01/2026 (seg) · GMUD", subtitle: "09:00-10:00 · 1:00", route: "/registros?dia=2026-01-05&entry=9" },
      ]);
      expect(groups.map((g) => g.kind)).toEqual(["note", "card", "document", "entry", "snippet"]);
      expect(groups[1].hits).toHaveLength(2);
    });
  });

  describe("labels + navigation set", () => {
    it("labels every kind and restricts navigation to navigable domains", () => {
      expect(KIND_LABEL.note).toBe("Nota");
      expect(KIND_LABEL.document).toBe("Documento");
      expect(KIND_LABEL.entry).toBe("Registro");
      for (const k of ["note", "ticket", "card", "document", "entry"]) expect(NAVIGABLE_KINDS.has(k as never)).toBe(true);
      for (const k of ["connection", "http", "snippet"]) expect(NAVIGABLE_KINDS.has(k as never)).toBe(false);
    });
  });
});
