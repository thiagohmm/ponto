import type { AggregateSpec } from "../api";

export function quoteIdent(dbType: string | undefined, name: string): string {
  const t = (dbType ?? "").toUpperCase();
  if (t === "MYSQL") return "`" + name.replace(/`/g, "``") + "`";
  if (t === "SQLSERVER") return "[" + name.replace(/\]/g, "]]") + "]";
  return '"' + name.replace(/"/g, '""') + '"';
}

export function qualifiedTable(dbType: string | undefined, schema: string | undefined, table: string): string {
  return schema ? `${quoteIdent(dbType, schema)}.${quoteIdent(dbType, table)}` : quoteIdent(dbType, table);
}

export function sqlLiteral(v: unknown): string {
  if (v === null || v === undefined) return "NULL";
  if (typeof v === "number" || typeof v === "boolean") return String(v);
  return "'" + String(v).replace(/'/g, "''") + "'";
}

/** Builds a CloudBeaver-style filter predicate for a cell value. */
export function buildFilterExpr(
  dbType: string | undefined,
  column: string,
  op: "=" | "!=" | "IS NULL" | "IS NOT NULL" | "LIKE" | ">" | "<",
  value: unknown,
): string {
  const col = quoteIdent(dbType, column);
  if (op === "IS NULL") return `${col} IS NULL`;
  if (op === "IS NOT NULL") return `${col} IS NOT NULL`;
  if (op === "LIKE") {
    const s = String(value ?? "").replace(/'/g, "''");
    return `${col} LIKE '%${s}%'`;
  }
  return `${col} ${op} ${sqlLiteral(value)}`;
}

/** Appends a predicate to an existing WHERE clause with AND. */
export function appendWhereClause(existing: string, predicate: string): string {
  const cur = existing.trim();
  if (!cur) return predicate;
  return `(${cur}) AND ${predicate}`;
}

/** Formats selected rows/columns for CloudBeaver Advanced Copy. */
export function formatRowsForCopy(
  format: "tsv" | "csv" | "json" | "sql-insert" | "sql-update" | "sql-in" | "markdown",
  columns: string[],
  rows: Record<string, unknown>[],
  opts?: { dbType?: string; schema?: string; table?: string; focusColumn?: string; primaryKeys?: string[] },
): string {
  const dbType = opts?.dbType ?? "POSTGRESQL";
  const target = qualifiedTable(dbType, opts?.schema, opts?.table || "tabela");

  if (format === "tsv" || format === "csv") {
    const sep = format === "tsv" ? "\t" : ",";
    const esc = (s: string) =>
      s.includes(sep) || s.includes('"') || s.includes("\n") ? `"${s.replace(/"/g, '""')}"` : s;
    const header = columns.map(esc).join(sep);
    const body = rows.map(r => columns.map(c => esc(r[c] == null ? "" : String(r[c]))).join(sep));
    return [header, ...body].join("\n");
  }

  if (format === "json") {
    const clean = rows.map(r => {
      const obj: Record<string, unknown> = {};
      for (const c of columns) obj[c] = r[c] ?? null;
      return obj;
    });
    return JSON.stringify(clean, null, 2);
  }

  if (format === "sql-insert") {
    const colList = columns.map(c => quoteIdent(dbType, c)).join(", ");
    return rows
      .map(r => `INSERT INTO ${target} (${colList}) VALUES (${columns.map(c => sqlLiteral(r[c])).join(", ")});`)
      .join("\n");
  }

  if (format === "sql-update") {
    const pks = opts?.primaryKeys?.length ? opts.primaryKeys : [columns[0]];
    const nonPk = columns.filter(c => !pks.includes(c));
    const setCols = nonPk.length ? nonPk : columns;
    return rows
      .map(r => {
        const setPart = setCols.map(c => `${quoteIdent(dbType, c)} = ${sqlLiteral(r[c])}`).join(", ");
        const wherePart = pks
          .map(k => (r[k] == null ? `${quoteIdent(dbType, k)} IS NULL` : `${quoteIdent(dbType, k)} = ${sqlLiteral(r[k])}`))
          .join(" AND ");
        return `UPDATE ${target} SET ${setPart} WHERE ${wherePart};`;
      })
      .join("\n");
  }

  if (format === "sql-in") {
    const col = opts?.focusColumn || columns[0];
    const uniqueVals = Array.from(new Set(rows.map(r => r[col]).filter(v => v !== null && v !== undefined)));
    return `${quoteIdent(dbType, col)} IN (${uniqueVals.map(sqlLiteral).join(", ")})`;
  }

  // markdown
  const esc = (s: string) => s.replace(/\|/g, "\\|").replace(/\r?\n/g, " ");
  const head = `| ${columns.map(esc).join(" | ")} |`;
  const sep = `| ${columns.map(() => "---").join(" | ")} |`;
  const lines = rows.map(r => `| ${columns.map(c => (r[c] == null ? "*NULL*" : esc(String(r[c])))).join(" | ")} |`);
  return [head, sep, ...lines].join("\n");
}

/** Lightweight SQL formatter (CloudBeaver "Format SQL"). */
export function formatSql(raw: string): string {
  const keywords = [
    "SELECT", "FROM", "WHERE", "INNER JOIN", "LEFT JOIN", "RIGHT JOIN", "FULL JOIN", "CROSS JOIN", "JOIN",
    "ON", "GROUP BY", "HAVING", "ORDER BY", "LIMIT", "OFFSET", "UNION ALL", "UNION",
    "INSERT INTO", "VALUES", "UPDATE", "SET", "DELETE FROM", "AND", "OR",
  ];
  let out = raw.replace(/\s+/g, " ").trim();
  for (const kw of keywords) {
    const re = new RegExp(`\\b${kw.replace(/ /g, "\\s+")}\\b`, "gi");
    const prefix = kw === "AND" || kw === "OR" ? "\n  " : kw === "SELECT" || kw === "INSERT INTO" || kw === "UPDATE" || kw === "DELETE FROM" ? "" : "\n";
    out = out.replace(re, `${prefix}${kw}`);
  }
  return out.replace(/^\n+/, "");
}

/** Extracts the single SQL statement under the cursor position (for Ctrl+Enter). */
export function extractStatementAtCursor(sql: string, cursorPos: number): string {
  const parts: { text: string; start: number; end: number }[] = [];
  let start = 0;
  let inSingle = false;
  let inDouble = false;
  for (let i = 0; i < sql.length; i++) {
    const c = sql[i];
    if (c === "'" && !inDouble) inSingle = !inSingle;
    else if (c === '"' && !inSingle) inDouble = !inDouble;
    else if (c === ";" && !inSingle && !inDouble) {
      parts.push({ text: sql.slice(start, i).trim(), start, end: i + 1 });
      start = i + 1;
    }
  }
  if (start < sql.length) {
    parts.push({ text: sql.slice(start).trim(), start, end: sql.length });
  }
  const hit = parts.find(p => cursorPos >= p.start && cursorPos <= p.end && p.text.length > 0);
  if (hit) return hit.text;
  return parts.find(p => p.text.length > 0)?.text ?? sql.trim();
}

export interface ColumnStats {
  column: string;
  total: number;
  nonNull: number;
  nulls: number;
  distinct: number;
  min?: string | number;
  max?: string | number;
  sum?: number;
  avg?: number;
}

export function computeColumnStats(columns: string[], rows: Record<string, unknown>[]): ColumnStats[] {
  return columns.map(col => {
    let nonNull = 0;
    let nulls = 0;
    const distinct = new Set<string>();
    const nums: number[] = [];
    const strs: string[] = [];

    for (const r of rows) {
      const v = r[col];
      if (v === null || v === undefined) {
        nulls++;
        continue;
      }
      nonNull++;
      const s = String(v);
      distinct.add(s);
      if (typeof v === "number" && Number.isFinite(v)) {
        nums.push(v);
      } else if (typeof v === "string" && s.trim() !== "" && !Number.isNaN(Number(s))) {
        nums.push(Number(s));
      } else {
        strs.push(s);
      }
    }

    const stats: ColumnStats = {
      column: col,
      total: rows.length,
      nonNull,
      nulls,
      distinct: distinct.size,
    };

    if (nums.length > 0 && nums.length === nonNull) {
      let min = nums[0], max = nums[0], sum = 0;
      for (const n of nums) {
        if (n < min) min = n;
        if (n > max) max = n;
        sum += n;
      }
      stats.min = min;
      stats.max = max;
      stats.sum = Number(sum.toFixed(4));
      stats.avg = Number((sum / nums.length).toFixed(4));
    } else if (strs.length > 0) {
      strs.sort();
      stats.min = strs[0];
      stats.max = strs[strs.length - 1];
    }
    return stats;
  });
}

/** Client-side GROUP BY aggregation for arbitrary SQL SELECT results. */
export function groupRowsLocally(
  rows: Record<string, unknown>[],
  groupBy: string[],
  aggregates: AggregateSpec[],
): { columns: string[]; rows: Record<string, unknown>[] } {
  const aggs = aggregates.length ? aggregates : [{ func: "COUNT" as const, column: "*" }];
  const buckets = new Map<string, { keys: Record<string, unknown>; items: Record<string, unknown>[] }>();

  for (const r of rows) {
    const keyParts = groupBy.map(g => (r[g] === null || r[g] === undefined ? "__NULL__" : String(r[g])));
    const mapKey = keyParts.join("\u0001");
    let bucket = buckets.get(mapKey);
    if (!bucket) {
      const keys: Record<string, unknown> = {};
      for (const g of groupBy) keys[g] = r[g] ?? null;
      bucket = { keys, items: [] };
      buckets.set(mapKey, bucket);
    }
    bucket.items.push(r);
  }

  const aggLabels = aggs.map(a => `${a.func.toLowerCase()}_${a.column === "*" ? "rows" : a.column}`);
  const outRows: Record<string, unknown>[] = [];
  for (const b of buckets.values()) {
    const out: Record<string, unknown> = { ...b.keys };
    aggs.forEach((a, idx) => {
      const label = aggLabels[idx];
      if (a.func === "COUNT") {
        out[label] = a.column === "*"
          ? b.items.length
          : b.items.filter(x => x[a.column] !== null && x[a.column] !== undefined).length;
      } else {
        const vals = b.items
          .map(x => Number(x[a.column]))
          .filter(n => Number.isFinite(n));
        if (vals.length === 0) {
          out[label] = null;
        } else if (a.func === "SUM") {
          out[label] = Number(vals.reduce((s, v) => s + v, 0).toFixed(4));
        } else if (a.func === "AVG") {
          out[label] = Number((vals.reduce((s, v) => s + v, 0) / vals.length).toFixed(4));
        } else if (a.func === "MIN") {
          out[label] = Math.min(...vals);
        } else if (a.func === "MAX") {
          out[label] = Math.max(...vals);
        }
      }
    });
    outRows.push(out);
  }

  const sortCol = aggLabels[0];
  outRows.sort((a, b) => Number(b[sortCol] ?? 0) - Number(a[sortCol] ?? 0));
  return { columns: [...groupBy, ...aggLabels], rows: outRows };
}
