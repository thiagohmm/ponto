/**
 * Tiny dependency-free tokenizer for code fences in note previews.
 * It is deliberately small: keywords, strings, comments, numbers and (for
 * markup languages) tags. It is not a parser — just enough for highlighting.
 */

export type CodeToken = { text: string; kind: "kw" | "str" | "com" | "num" | "tag" | "punct" | "txt" };

const KEYWORDS = new Set([
  // C-like / Java / JS / TS / Go / C#
  "abstract","as","async","await","boolean","break","case","catch","class","const","continue",
  "default","delete","do","else","enum","extends","export","finally","finally","for","from","function",
  "get","if","implements","import","in","instanceof","int","interface","is","let","new","null","of",
  "package","private","protected","public","record","return","sealed","set","static","super","switch",
  "this","throw","throws","true","false","null","void","var","while","yield","yield","use","with",
  // dynamic / functional
  "def","lambda","match","when","then","end","pass","yield","fn","struct","impl","trait","letmut",
  "mut","self","proc","clause","do","recurse","fix","get","set","filter","map","fold","where",
  "until","if","elif","else","esac","done","do","case","esac","fi","then","else","elif","until",
  "done","case","esac","fi","if","then","else","fi","case","esac","while","until","do","done",
]);

const HASH_COMMENT_LANGS = new Set(["sh","bash","zsh","shell","fish","yaml","yml","toml","conf","ini","cfg","nginx","dockerfile","makefile","mk","rb","ruby","go"]);

const HTML_LANGS = new Set(["html","xml","vue","svelte","jsx","tsx","php","blade"]);

function langKey(lang: string): string {
  return (lang || "").toLowerCase().split(/[\s,]/)[0].trim();
}

export function tokenizeCode(code: string, lang: string): CodeToken[] {
  const key = langKey(lang);
  const tokens: CodeToken[] = [];
  const isHtml = HTML_LANGS.has(key);
  const hashComment = HASH_COMMENT_LANGS.has(key) || key === "py" || key === "python";
  let i = 0;
  const n = code.length;
  let buf = "";
  const flush = () => {
    if (!buf) return;
    // identifier?
    const m = /^[\w$:]+$/.exec(buf);
    if (m) {
      const w = buf;
      if (KEYWORDS.has(w.toLowerCase())) tokens.push({ text: w, kind: "kw" });
      else if (/^\d+(\.\d+)?$/.test(w)) tokens.push({ text: w, kind: "num" });
      else tokens.push({ text: w, kind: "txt" });
    } else {
      tokens.push({ text: buf, kind: "txt" });
    }
    buf = "";
  };

  while (i < n) {
    const c = code[i];
    // block comment /* */
    if (code.startsWith("/*", i)) {
      flush();
      const end = code.indexOf("*/", i + 2);
      const stop = end < 0 ? n : end + 2;
      tokens.push({ text: code.slice(i, stop), kind: "com" });
      i = stop;
      continue;
    }
    // line comment
    if (hashComment ? c === "#" : c === "/" && code[i + 1] === "/") {
      flush();
      const end = code.indexOf("\n", i);
      const stop = end < 0 ? n : end;
      tokens.push({ text: code.slice(i, stop), kind: "com" });
      i = stop;
      continue;
    }
    // strings
    if (c === '"' || c === "'" || c === "`") {
      flush();
      const q = c;
      let j = i + 1;
      while (j < n) {
        if (code[j] === "\\") { j += 2; continue; }
        if (code[j] === q) { j++; break; }
        j++;
      }
      tokens.push({ text: code.slice(i, j), kind: "str" });
      i = j;
      continue;
    }
    // HTML tags
    if (isHtml && c === "<") {
      flush();
      // match to the next ">", up to 4k chars
      const m2 = /^<([\s\S]{0,4000}?)>/.exec(code.slice(i, i + 4001));
      if (m2) {
        const text = m2[0];
        // split inside tag: distinguish the bracket text as "tag"
        tokens.push({ text, kind: "tag" });
        i += text.length;
        continue;
      }
      tokens.push({ text: "<", kind: "punct" });
      i++;
      continue;
    }
    // number
    if (c >= "0" && c <= "9") {
      flush();
      let j = i;
      while (j < n && /[\w.x-]/.test(code[j])) j++;
      tokens.push({ text: code.slice(i, j), kind: "num" });
      i = j;
      continue;
    }
    // whitespace
    if (/\s/.test(c)) {
      flush();
      tokens.push({ text: c, kind: "txt" });
      i++;
      continue;
    }
    // punctuation
    if ("{}()[]<>;:,.?=!&|".includes(c)) {
      flush();
      tokens.push({ text: c, kind: "punct" });
      i++;
      continue;
    }
    buf += c;
    i++;
  }
  flush();
  return tokens;
}
