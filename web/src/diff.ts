/** Minimal line diff for the revisions panel — no dependencies. */

export type DiffOp = { op: "same" | "add" | "del"; text: string };

export function diffLines(oldText: string, newText: string): DiffOp[] {
  const a = oldText.split("\n");
  const b = newText.split("\n");
  // shared prefix and suffix
  let start = 0;
  while (start < a.length && start < b.length && a[start] === b[start]) start++;
  let endA = a.length, endB = b.length;
  while (endA > start && endB > start && a[endA - 1] === b[endB - 1]) { endA--; endB--; }
  const out: DiffOp[] = [];
  for (let i = 0; i < start; i++) out.push({ op: "same", text: a[i] });
  for (let i = start; i < endA; i++) out.push({ op: "del", text: a[i] });
  for (let i = start; i < endB; i++) out.push({ op: "add", text: b[i] });
  for (let i = endA; i < a.length; i++) out.push({ op: "same", text: a[i] });
  return out;
}

/** Word-ish summary of a revision, for list rows. */
export function describeChange(oldText: string, newText: string): string {
  const ops = diffLines(oldText, newText);
  const added = ops.filter((o) => o.op === "add").length;
  const removed = ops.filter((o) => o.op === "del").length;
  if (!added && !removed) return "sem alterações";
  const parts: string[] = [];
  if (added) parts.push(`+${added} linha${added === 1 ? "" : "s"}`);
  if (removed) parts.push(`−${removed} linha${removed === 1 ? "" : "s"}`);
  return parts.join(" / ");
}
