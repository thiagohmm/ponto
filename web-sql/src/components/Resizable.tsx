import { useRef } from "react";

/**
 * Draggable divider used to resize panels / sidebars by mouse.
 * onDelta receives total pixel delta since drag start.
 */
export function PanelResizer(props: {
  direction?: "vertical" | "horizontal"; // vertical = drag horizontally (changes left panel width)
  onDragStart?: () => void;
  onDragEnd?: () => void;
  onDelta: (delta: number) => void;
}) {
  const { direction = "vertical", onDelta, onDragStart, onDragEnd } = props;
  const state = useRef<{ startPos: number; total: number } | null>(null);

  const onMouseDown = (e: React.MouseEvent) => {
    e.preventDefault();
    const startPos = direction === "vertical" ? e.clientX : e.clientY;
    state.current = { startPos, total: 0 };
    onDragStart?.();
    document.body.style.userSelect = "none";
    document.body.style.cursor = direction === "vertical" ? "col-resize" : "row-resize";

    const move = (ev: MouseEvent) => {
      const pos = direction === "vertical" ? ev.clientX : ev.clientY;
      state.current!.total = pos - startPos;
      onDelta(state.current!.total);
    };
    const up = () => {
      window.removeEventListener("mousemove", move);
      window.removeEventListener("mouseup", up);
      document.body.style.userSelect = "";
      document.body.style.cursor = "";
      onDragEnd?.();
    };
    window.addEventListener("mousemove", move);
    window.addEventListener("mouseup", up);
  };

  return (
    <div
      className={`ds-resizer ${direction === "vertical" ? "ds-resizer-v" : "ds-resizer-h"}`}
      onMouseDown={onMouseDown}
      role="separator"
      aria-orientation={direction === "vertical" ? "vertical" : "horizontal"}
    />
  );
}

/** Persist a number to localStorage. */
export function loadStoredNumber(key: string, fallback: number): number {
  try {
    const raw = localStorage.getItem(key);
    if (!raw) return fallback;
    const n = Number(raw);
    return Number.isFinite(n) ? n : fallback;
  } catch {
    return fallback;
  }
}

export function storeNumber(key: string, value: number) {
  try { localStorage.setItem(key, String(value)); } catch { /* ignore */ }
}

/** Hook: attach window-level mousemove/up for a column resize handle. */
export function useColumnDrag() {
  return (startX: number, _startWidth: number, onDelta: (dx: number) => void, onEnd?: () => void) => {
    const move = (ev: MouseEvent) => onDelta(ev.clientX - startX);
    const up = () => {
      window.removeEventListener("mousemove", move);
      window.removeEventListener("mouseup", up);
      onEnd?.();
    };
    window.addEventListener("mousemove", move);
    window.addEventListener("mouseup", up);
  };
}
