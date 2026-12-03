import type React from "react";

const FONT = "Inter, -apple-system, BlinkMacSystemFont, 'Segoe UI', Roboto, sans-serif";

// Mesmas cores do app Ponto: fundo claro, cards brancos, acento azul #007aff.
export const theme = {
  bg: "#f5f5f7",
  panel: "#ffffff",
  panelAlt: "#f5f5f7",
  border: "#e5e5ea",
  borderStrong: "#d2d2d7",
  text: "#1d1d1f",
  muted: "#6e6e73",
  accent: "#007aff",
  accentHover: "#0062cc",
  accentSoft: "#e5f0ff",
  accent2: "#5ac8fa",
  danger: "#e41c15",
  dangerSoft: "#fee2e2",
  ok: "#248a3d",
  okSoft: "#dcfce7",
  warn: "#b45309",
  codeBg: "#1d1d1f",
  codeText: "#e8e8ed",
  shadow: "0 1px 2px rgba(0,0,0,.05), 0 1px 3px rgba(0,0,0,.07)",
  shadowLg: "0 12px 36px rgba(0,0,0,.07)",
};

export function Btn({ variant, style, ...props }: React.ButtonHTMLAttributes<HTMLButtonElement> & { variant?: "primary" | "ghost" | "danger" | "soft" | "success" }) {
  const v = variant ?? "primary";
  const base: React.CSSProperties = {
    fontFamily: FONT, fontSize: 13, padding: "6px 14px", borderRadius: 8,
    border: "1px solid transparent", cursor: "pointer", fontWeight: 600,
    transition: "all .15s ease", letterSpacing: 0.1,
  };
  const styles: Record<string, React.CSSProperties> = {
    primary: { ...base, background: theme.accent, color: "#fff", boxShadow: "0 1px 2px rgba(0,122,255,.35)" },
    soft: { ...base, background: theme.accentSoft, color: theme.accent, borderColor: "transparent" },
    ghost: { ...base, background: "#fff", color: theme.text, borderColor: theme.borderStrong, boxShadow: "0 1px 1px rgba(16,24,40,.04)" },
    danger: { ...base, background: theme.dangerSoft, color: theme.danger, borderColor: "transparent" },
    success: { ...base, background: "#16a34a", color: "#fff", boxShadow: "0 1px 2px rgba(22,163,74,.4)" },
  };
  return <button {...props} style={{ ...styles[v], ...style }} />;
}

export function Card(props: React.HTMLAttributes<HTMLDivElement>) {
  return <div style={{ background: theme.panel, border: `1px solid ${theme.border}`, borderRadius: 14, boxShadow: theme.shadow, ...props.style }} {...props} />;
}

export function Field(props: { label: string; children: React.ReactNode }) {
  return (
    <label style={{ display: "block", marginBottom: 10 }}>
      <div style={{ fontSize: 11.5, fontWeight: 700, color: theme.muted, marginBottom: 5, textTransform: "uppercase", letterSpacing: 0.5 }}>{props.label}</div>
      {props.children}
    </label>
  );
}

export const inputStyle: React.CSSProperties = {
  width: "100%", boxSizing: "border-box", fontSize: 13, fontFamily: FONT,
  padding: "7px 10px", borderRadius: 8, border: `1px solid ${theme.borderStrong}`, background: "#fff", color: theme.text,
  transition: "border-color .15s ease, box-shadow .15s ease",
};

export function Badge(props: { children: React.ReactNode; color?: string }) {
  return (
    <span style={{
      display: "inline-block", fontSize: 10.5, fontWeight: 700, padding: "2px 8px", borderRadius: 99,
      background: props.color ?? theme.accentSoft, color: props.color ? "#fff" : theme.accent,
      textTransform: "uppercase", letterSpacing: 0.4, lineHeight: 1.5,
    }}>{props.children}</span>
  );
}

export function ErrorBanner(props: { msg: string | null }) {
  if (!props.msg) return null;
  return (
    <div style={{
      background: theme.dangerSoft, color: theme.danger, border: "1px solid #fecaca",
      borderRadius: 8, padding: "10px 12px", fontSize: 13, margin: "8px 0",
    }}>{props.msg}</div>
  );
}

export function Loading(props: { msg?: string }) {
  return (
    <div style={{ color: theme.muted, fontSize: 13, padding: 28, textAlign: "center" }}>
      <span className="ds-pulse">◈</span> {props.msg ?? "Carregando…"}
    </div>
  );
}
