/**
 * SQL editor autocomplete support: keyword catalog per database, context detection
 * (what the user is typing right now) and ranking of suggestions.
 *
 * Context detection is intentionally simple/regex based: it only needs to guess
 * "table name" vs "column name" vs "keyword" for the word under the caret.
 */

export type SuggestionKind = "keyword" | "table" | "column" | "function" | "snippet";

export interface Suggestion {
  /** Text inserted on accept. */
  label: string;
  /** Secondary text shown on the right (schema, type, kind…). */
  detail?: string;
  kind: SuggestionKind;
}

/** Common ANSI-ish keywords + functions shared by every supported database. */
const COMMON_KEYWORDS = [
  "SELECT", "FROM", "WHERE", "GROUP BY", "ORDER BY", "HAVING", "JOIN", "INNER JOIN",
  "LEFT JOIN", "RIGHT JOIN", "FULL OUTER JOIN", "CROSS JOIN", "ON", "AS", "AND", "OR",
  "NOT", "NULL", "IS NULL", "IS NOT NULL", "IN", "EXISTS", "BETWEEN", "LIKE", "ILIKE",
  "DISTINCT", "LIMIT", "OFFSET", "FETCH FIRST", "UNION", "UNION ALL", "INTERSECT", "EXCEPT",
  "INSERT INTO", "VALUES", "UPDATE", "SET", "DELETE FROM", "CREATE TABLE", "CREATE VIEW",
  "ALTER TABLE", "DROP TABLE", "TRUNCATE TABLE", "WITH", "CASE", "WHEN", "THEN", "ELSE", "END",
  "ASC", "DESC", "PRIMARY KEY", "FOREIGN KEY", "INDEX", "CONSTRAINT", "DEFAULT", "COMMIT",
  "ROLLBACK", "BEGIN", "EXPLAIN", "CAST", "COALESCE", "NULLIF",
];

const COMMON_FUNCTIONS = [
  "COUNT", "SUM", "AVG", "MIN", "MAX", "ROUND", "ABS", "UPPER", "LOWER", "TRIM", "LENGTH",
  "SUBSTRING", "REPLACE", "CONCAT", "CURRENT_DATE", "CURRENT_TIMESTAMP",
];

const DB_KEYWORDS: Record<string, string[]> = {
  POSTGRESQL: ["RETURNING", "SERIAL", "GENERATED", "ARRAY_AGG", "STRING_AGG", "JSONB", "ON CONFLICT", "DO UPDATE", "LATERAL", "SIMILAR TO", "DATE_TRUNC", "TO_CHAR"],
  ORACLE: ["SYSDATE", "DUAL", "FETCH NEXT", "ROWNUM", "NVL", "DECODE", "CONNECT BY", "MINUS", "VARCHAR2", "TO_DATE", "LISTAGG", "INTERVAL"],
  MYSQL: ["AUTO_INCREMENT", "ENGINE=InnoDB", "IFNULL", "NOW()", "LIMIT x, y", "GROUP_CONCAT", "ON DUPLICATE KEY UPDATE", "JSON_EXTRACT"],
  SQLSERVER: ["TOP", "GETDATE()", "ISNULL", "NVARCHAR", "IDENTITY", "WITH (NOLOCK)", "OFFSET x ROWS FETCH NEXT y ROWS ONLY", "SCOPE_IDENTITY()"],
};

const KEYWORDS: string[] = [
  ...COMMON_KEYWORDS,
  ...Object.values(DB_KEYWORDS).flat(),
];

const FUNCTIONS: string[] = [...COMMON_FUNCTIONS, ...Object.values(DB_KEYWORDS).flat()];

/** Clauses where the next identifier is expected to be a table/view name. */
const TABLE_CONTEXT = /\b(from|join|update|into|table|truncate\s+table|desc(ribe)?)\s+$/i;
/** Clauses where the next identifier is expected to be a column name. */
const COLUMN_CONTEXT = /\b(select|where|and|or|on|set|by|having|order\s+by|group\s+by|distinct|using)\s+$/i;
/** Alias already typed after a table (e.g. `FROM clients c.` → columns of the alias). */
const QUALIFIED_REF = /([A-Za-z_][A-Za-z0-9_$#]*)\.([A-Za-z0-9_$#]*)?$/;

export interface CompletionContext {
  /** Word typed right before the caret (may be empty). */
  prefix: string;
  /** What the popup should suggest. */
  kind: "keyword" | "table" | "column";
  /** Table qualifier when the text is `schema.` or `table.` */
  qualifier?: string;
  /** Text that must be replaced on accept (the word under the caret). */
  replaceFrom: number;
  replaceTo: number;
}

/**
 * Inspects the SQL up to the caret and reports what should be completed.
 * `text` is the whole editor content; `cursor` is the caret offset inside it.
 */
export function detectContext(text: string, cursor: number): CompletionContext {
  const before = text.slice(0, Math.max(0, Math.min(cursor, text.length)));

  // Word currently under the caret: letters, digits, _ $ # (also quoted identifiers).
  const wordMatch = before.match(/(["'`]?)([A-Za-z0-9_$#]*)$/);
  const prefix = wordMatch ? wordMatch[2] : "";
  const replaceFrom = before.length - prefix.length;
  const replaceTo = before.length;

  // `schema.table` or `alias.` qualification
  const qual = before.match(QUALIFIED_REF);
  if (qual) {
    return {
      prefix,
      kind: "column",
      qualifier: qual[1],
      replaceFrom,
      replaceTo,
    };
  }

  const tail = before.slice(-64);
  if (TABLE_CONTEXT.test(tail)) return { prefix, kind: "table", replaceFrom, replaceTo };
  if (COLUMN_CONTEXT.test(tail)) return { prefix, kind: "column", replaceFrom, replaceTo };

  // No clause context (start of statement, after a comma, etc.) → keywords win.
  return { prefix, kind: "keyword", replaceFrom, replaceTo };
}

/** Strips identifier quotes (`"x"`, `` `x` ``, `[x]`) so names match metadata. */
function unquote(ident: string): string {
  if (/^['"`][\s\S]*['"`]$/.test(ident) || /^\[.*\]$/.test(ident)) return ident.slice(1, -1);
  return ident;
}

const IDENT = String.raw`(?:"[^"]+"|\`[^\`]+\`|\[[^\]]+\]|[A-Za-z_][A-Za-z0-9_$#]*)`;

/**
 * Best guess of the table the user is working on: the last `FROM|JOIN|UPDATE|INTO <table>`
 * before the caret. Used to fetch the columns that make sense right now.
 */
export function tableHint(text: string, cursor: number): { schema?: string; table?: string } | null {
  const before = text.slice(0, Math.max(0, Math.min(cursor, text.length)));
  const re = new RegExp(String.raw`\b(?:from|join|update|into)\s+(${IDENT})(?:\s*\.\s*(${IDENT}))?`, "gi");
  let last: { schema?: string; table?: string } | null = null;
  let m: RegExpExecArray | null;
  while ((m = re.exec(before)) !== null) {
    const a = unquote(m[1]);
    const b = m[2] ? unquote(m[2]) : null;
    // `FROM schema.table` → first part is the schema; `FROM table` → just the table.
    last = b ? { schema: a, table: b } : { table: a };
  }
  return last;
}

function rankStrings(items: string[], prefix: string, limit: number): string[] {
  const p = prefix.trim().toLowerCase();
  const scored: { s: string; score: number }[] = [];
  for (const s of items) {
    const l = s.toLowerCase();
    if (p && !l.startsWith(p)) continue;
    scored.push({ s, score: l.startsWith(p) ? 0 : 1 });
  }
  scored.sort((a, b) => a.score - b.score || a.s.length - b.s.length || a.s.localeCompare(b.s));
  return scored.slice(0, limit).map(x => x.s);
}

/** Keyword/function suggestions for the current prefix. */
export function keywordSuggestions(prefix: string, dbType?: string, limit = 40): Suggestion[] {
  const t = (dbType ?? "").toUpperCase();
  const dbSpecific = DB_KEYWORDS[t] ?? [];
  const words = [...new Set([...dbSpecific, ...KEYWORDS, ...FUNCTIONS])];
  const out: Suggestion[] = [];
  for (const w of rankStrings(words, prefix, limit)) {
    const isFunction = FUNCTIONS.includes(w);
    out.push({ label: w, kind: isFunction ? "function" : "keyword", detail: isFunction ? "função" : "SQL" });
  }
  return out;
}

export interface CompletionApiItem {
  name: string;
  schema?: string;
  type?: string;
  kind?: string;
}

/** Merges keyword + table + column suggestions, tables first when they match. */
export function mergeSuggestions(
  ctx: CompletionContext,
  tables: CompletionApiItem[],
  columns: CompletionApiItem[],
  dbType?: string,
  limit = 60,
): Suggestion[] {
  const out: Suggestion[] = [];
  const p = ctx.prefix.toLowerCase();

  const tableItems: Suggestion[] = tables
    .filter(t => t?.name && (!p || t.name.toLowerCase().includes(p)))
    .map(t => ({
      label: t.name,
      detail: `${t.schema ? t.schema + "." : ""}${t.kind === "view" ? "view" : "tabela"}`,
      kind: "table" as const,
    }));

  const columnItems: Suggestion[] = columns
    .filter(c => c?.name && (!p || c.name.toLowerCase().includes(p)))
    .map(c => ({
      label: c.name,
      detail: c.type ? `coluna · ${c.type}` : "coluna",
      kind: "column" as const,
    }));

  // Columns are only useful after a table/alias; keywords only without a strong context.
  if (ctx.kind === "table") out.push(...tableItems);
  if (ctx.kind === "column") out.push(...columnItems, ...tableItems);
  if (out.length === 0) out.push(...keywordSuggestions(ctx.prefix, dbType, limit));

  // Qualifier typed (schema./table.) → filter tables by that qualifier too.
  if (ctx.qualifier && out.length > 0) {
    const q = ctx.qualifier.toLowerCase();
    const filtered = out.filter(s => (s.detail ?? "").toLowerCase().includes(q));
    if (filtered.length > 0) return filtered.slice(0, limit);
  }

  return out.slice(0, limit);
}