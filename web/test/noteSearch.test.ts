import { expect, it } from "vitest";
import { highlightMatches, normalize, noteHaystack, noteMatches, noteMatchesNormalized, queryTerms } from "../src/pages/noteSearch";
import type { Note } from "../src/types";

const note = (over: Partial<Note> = {}): Note => ({
  revision: 1, id: 1, title: "", body: "", crea: "", upd: "",
  folderId: null, tagIds: [], fileNames: [], ...over,
});

it("normalizes case and accents", () => {
  expect(normalize("Ação")).toBe("acao");
  expect(normalize("PONTOS")).toBe("pontos");
});

it("builds the haystack from title, body, tags and attachments", () => {
  const n = note({ title: "t", body: "b", tagIds: [7], fileNames: ["f.pdf"] });
  expect(noteHaystack(n, (id) => (id === 7 ? "tag" : ""))).toBe("t b tag f.pdf");
});

it("matches when every word appears, in any field, order-insensitive", () => {
  const n = note({ title: "ponto", body: "folha", tagIds: [1], fileNames: ["contrato.pdf"] });
  const hay = noteHaystack(n, () => "urgente");
  expect(noteMatches("ponto folha", hay)).toBe(true);
  expect(noteMatches("folha ponto", hay)).toBe(true);
  expect(noteMatches("contrato", hay)).toBe(true);
  expect(noteMatches("urgente", hay)).toBe(true);
  expect(noteMatches("reuniao", noteHaystack(note({ title: "reunião" }), () => ""))).toBe(true);
});

it("rejects a missing word and accepts an empty query", () => {
  const hay = noteHaystack(note({ title: "ponto", body: "folha" }), () => "");
  expect(noteMatches("ponto inexistente", hay)).toBe(false);
  expect(noteMatches("", hay)).toBe(true);
  expect(noteMatches("   ", hay)).toBe(true);
});

it("matches pre-normalized haystacks using queryTerms", () => {
  const norm = normalize(noteHaystack(note({ title: "Reunião Técnica", body: "Ação urgente" }), () => ""));
  expect(noteMatchesNormalized(queryTerms("reuniao acao"), norm)).toBe(true);
  expect(noteMatchesNormalized(queryTerms("reuniao ausente"), norm)).toBe(false);
  expect(noteMatchesNormalized(queryTerms("  "), norm)).toBe(true);
});

it("highlights case-insensitive matches keeping the original text", () => {
  expect(highlightMatches("Gmud aplicada", "gmud")).toEqual([
    { text: "Gmud", match: true }, { text: " aplicada", match: false },
  ]);
  expect(highlightMatches("gmud aplicada", "GMUD")).toEqual([
    { text: "gmud", match: true }, { text: " aplicada", match: false },
  ]);
});

it("highlights accent-insensitive matches mapping back to the original text", () => {
  expect(highlightMatches("Reunião de equipe", "reuniao")).toEqual([
    { text: "Reunião", match: true }, { text: " de equipe", match: false },
  ]);
});

it("highlights several terms in any order and merges overlaps", () => {
  expect(highlightMatches("Banco de dados - GMUD", "gmud banco")).toEqual([
    { text: "Banco", match: true }, { text: " de dados - ", match: false }, { text: "GMUD", match: true },
  ]);
  expect(highlightMatches("aabaa", "ab ba")).toEqual([
    { text: "a", match: false }, { text: "aba", match: true }, { text: "a", match: false },
  ]);
});

it("returns a plain segment when the query does not match or is empty", () => {
  expect(highlightMatches("texto qualquer", "gmud")).toEqual([{ text: "texto qualquer", match: false }]);
  expect(highlightMatches("texto qualquer", "")).toEqual([{ text: "texto qualquer", match: false }]);
  expect(highlightMatches("", "gmud")).toEqual([]);
});
