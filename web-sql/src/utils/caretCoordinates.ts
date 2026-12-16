/**
 * Caret position inside a <textarea>, measured with a hidden mirror div.
 * Keeps the autocomplete popup glued to the caret without external dependencies.
 */

export interface CaretPosition {
  /** Viewport coordinates (px) of the caret, ready for `position: fixed`. */
  top: number;
  left: number;
  /** Height of one text line (px). */
  lineHeight: number;
}

const PROPS_COPY = [
  "boxSizing", "width", "borderWidth", "paddingLeft", "paddingRight", "paddingTop", "paddingBottom",
  "fontFamily", "fontSize", "fontWeight", "fontStyle", "fontVariant", "letterSpacing", "wordSpacing",
  "textIndent", "whiteSpace", "wordBreak", "overflowWrap", "lineHeight", "tabSize",
] as const;

let mirror: HTMLDivElement | null = null;

function getMirror(): HTMLDivElement {
  if (mirror && mirror.isConnected) return mirror;
  const el = document.createElement("div");
  el.setAttribute("aria-hidden", "true");
  el.style.position = "fixed";
  el.style.top = "0";
  el.style.left = "-99999px";
  el.style.visibility = "hidden";
  el.style.whiteSpace = "pre";
  el.style.overflowWrap = "normal";
  el.style.wordBreak = "normal";
  document.body.appendChild(el);
  mirror = el;
  return el;
}

/** Returns viewport coordinates of the caret, or null when the element is detached. */
export function getCaretCoordinates(el: HTMLTextAreaElement, cursor: number): CaretPosition | null {
  const style = window.getComputedStyle(el);
  const m = getMirror();

  for (const prop of PROPS_COPY) {
    const value = (style as unknown as Record<string, string>)[prop];
    if (value != null) (m.style as unknown as Record<string, string>)[prop] = value;
  }
  m.style.borderStyle = style.borderStyle;
  m.textContent = "";

  const marker = document.createElement("span");
  marker.textContent = "\u200b";
  const text = document.createTextNode(el.value.slice(0, Math.max(0, Math.min(cursor, el.value.length))));
  m.appendChild(text);
  m.appendChild(marker);

  const rect = el.getBoundingClientRect();
  const markerRect = marker.getBoundingClientRect();
  const lineHeight = parseFloat(style.lineHeight || "16") || 16;

  return {
    top: rect.top + markerRect.top,
    left: rect.left + markerRect.left,
    lineHeight,
  };
}