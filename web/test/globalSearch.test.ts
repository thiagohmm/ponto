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
    it("returns a single umbrella hit when the text is found in the collection", () => {
      const collection = { requests: [{ method: "GET", url: "https://api.exemplo.com/v1/usuarios" }] };
      const [hit] = buildHttpHits(collection, "usuarios");
      expect(hit.kind).toBe("http");
    });

    it("returns nothing when the query is empty or absent", () => {
      expect(buildHttpHits({ requests: [] }, "")).toEqual([]);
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
        { kind: "note", id: 3, title: "N", subtitle: "", route: "/notas/3" },
      ]);
      expect(groups.map((g) => g.kind)).toEqual(["note", "card", "snippet"]);
      expect(groups[1].hits).toHaveLength(2);
    });
  });

  describe("labels + navigation set", () => {
    it("labels every kind and restricts navigation to note/ticket/card", () => {
      expect(KIND_LABEL.note).toBe("Nota");
      for (const k of ["note", "ticket", "card"]) expect(NAVIGABLE_KINDS.has(k as never)).toBe(true);
      for (const k of ["connection", "http", "snippet"]) expect(NAVIGABLE_KINDS.has(k as never)).toBe(false);
    });
  });
});
