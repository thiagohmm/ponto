import type React from "react";

const FONT = "-apple-system, BlinkMacSystemFont, 'Segoe UI', Roboto, sans-serif";

export const theme = {
  bg: "#eef1f7",
  panel: "#ffffff",
  panelAlt: "#f7f8fc",
  border: "#e2e6ee",
  borderStrong: "#cbd2dd",
  text: "#1e2430",
  muted: "#64707f",
  accent: "#4f46e5",
  accentHover: "#4338ca",
  accentSoft: "#e6e7fd",
  accent2: "#0ea5e9",
  danger: "#dc2626",
  dangerSoft: "#fee2e2",
  ok: "#15803d",
  okSoft: "#dcfce7",
  warn: "#b45309",
  codeBg: "#0d1220",
  codeText: "#dbe4f3",
  shadow: "0 1px 2px rgba(16,24,40,.06), 0 1px 3px rgba(16,24,40,.08)",
  shadowLg: "0 12px 32px -12px rgba(16,24,40,.28)",
};

export function Btn(props: React.ButtonHTMLAttributes<HTMLButtonElement> & { variant?: "primary" | "ghost" | "danger" | "soft" | "success" }) {
  const v = props.variant ?? "primary";
  const base: React.CSSProperties = {
    fontFamily: FONT, fontSize: 13, padding: "6px 14px", borderRadius: 8,
    border: "1px solid transparent", cursor: "pointer", fontWeight: 600,
    transition: "all .15s ease", letterSpacing: 0.1,
  };
  const styles: Record<string, React.CSSProperties> = {
    primary: { ...base, background: `linear-gradient(180deg, ${theme.accent}, ${theme.accentHover})`, color: "#fff", boxShadow: "0 1px 2px rgba(79,70,229,.4)" },
    soft: { ...base, background: theme.accentSoft, color: theme.accent, borderColor: "transparent" },
    ghost: { ...base, background: "#fff", color: theme.text, borderColor: theme.borderStrong, boxShadow: "0 1px 1px rgba(16,24,40,.04)" },
    danger: { ...base, background: theme.dangerSoft, color: theme.danger, borderColor: "transparent" },
    success: { ...base, background: "#16a34a", color: "#fff", boxShadow: "0 1px 2px rgba(22,163,74,.4)" },
  };
  return <button style={{ ...styles[v], ...props.style }} {...props} />;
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
