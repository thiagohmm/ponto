import type { Note } from "../types";
import { tagIds } from "./noteTree";

/** Lowercase and strip diacritics so "ação" matches "acao". */
export function normalize(s: string): string {
  return s.toLowerCase().normalize("NFD").replace(/[\u0300-\u036f]/g, "");
}

/** Everything searchable in a note: title, body, tag names and attachment names. */
export function noteHaystack(n: Note, tagName: (id: number) => string): string {
  return [n.title, n.body, ...tagIds(n).map(tagName), ...(n.fileNames ?? [])].join(" ");
}

/** Pre-split normalized search terms for fast matching across many notes. */
export function queryTerms(query: string): string[] {
  const needle = query.trim();
  if (!needle) return [];
  return needle.split(/\s+/).map(normalize).filter(Boolean);
}

/** Fast match against a haystack already normalized with {@link normalize}. */
export function noteMatchesNormalized(terms: string[], normalizedHaystack: string): boolean {
  if (terms.length === 0) return true;
  return terms.every((term) => normalizedHaystack.includes(term));
}

/** True when every word of the query appears in the haystack (case/accent insensitive). */
export function noteMatches(query: string, haystack: string): boolean {
  const terms = queryTerms(query);
  if (terms.length === 0) return true;
  return noteMatchesNormalized(terms, normalize(haystack));
}

/** One piece of text: `match` segments are rendered highlighted. */
export type TextSegment = { text: string; match: boolean };

/**
 * Splits `text` into segments marking every occurrence of every query term
 * (case/accent insensitive, any order), so the UI can render `<mark>` safely
 * without `dangerouslySetInnerHTML`. Overlapping matches are merged; an empty
 * or non-matching query yields a single plain segment.
 */
export function highlightMatches(text: string, query: string): TextSegment[] {
  if (!text) return [];
  const terms = queryTerms(query);
  if (terms.length === 0) return [{ text, match: false }];
  // Normalize one character at a time so every normalized index maps back to
  // the original one (combining marks are already stripped by `normalize`).
  let norm = "";
  const map: number[] = [];
  for (let i = 0; i < text.length; i++) {
    const folded = normalize(text[i]);
    for (let k = 0; k < folded.length; k++) {
      norm += folded[k];
      map.push(i);
    }
  }
  const ranges: [number, number][] = [];
  for (const term of terms) {
    let at = norm.indexOf(term);
    while (at >= 0) {
      ranges.push([map[at], map[at + term.length - 1] + 1]);
      at = norm.indexOf(term, at + term.length);
    }
  }
  if (ranges.length === 0) return [{ text, match: false }];
  ranges.sort((a, b) => a[0] - b[0]);
  const merged: [number, number][] = [];
  for (const r of ranges) {
    const last = merged[merged.length - 1];
    if (last && r[0] <= last[1]) last[1] = Math.max(last[1], r[1]);
    else merged.push([r[0], r[1]]);
  }
  const out: TextSegment[] = [];
  let pos = 0;
  for (const [s, e] of merged) {
    if (s > pos) out.push({ text: text.slice(pos, s), match: false });
    out.push({ text: text.slice(s, e), match: true });
    pos = e;
  }
  if (pos < text.length) out.push({ text: text.slice(pos), match: false });
  return out;
}
