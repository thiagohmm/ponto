import type React from "react";

const FONT = "-apple-system, BlinkMacSystemFont, 'Segoe UI', Roboto, sans-serif";

export const theme = {
  bg: "#f6f7f9",
  panel: "#ffffff",
  border: "#e2e5ea",
  borderStrong: "#d3d7de",
  text: "#24292f",
  muted: "#6b7280",
  accent: "#2563eb",
  accentSoft: "#dbeafe",
  danger: "#dc2626",
  dangerSoft: "#fee2e2",
  ok: "#15803d",
  warn: "#b45309",
  codeBg: "#0f172a",
  codeText: "#e2e8f0",
};

export function Btn(props: React.ButtonHTMLAttributes<HTMLButtonElement> & { variant?: "primary" | "ghost" | "danger" | "soft" }) {
  const v = props.variant ?? "primary";
  const base: React.CSSProperties = {
    fontFamily: FONT, fontSize: 13, padding: "6px 14px", borderRadius: 6,
    border: "1px solid transparent", cursor: "pointer", fontWeight: 600,
  };
  const styles: Record<string, React.CSSProperties> = {
    primary: { ...base, background: theme.accent, color: "#fff", borderColor: theme.accent },
    soft: { ...base, background: theme.accentSoft, color: theme.accent, borderColor: "transparent" },
    ghost: { ...base, background: "transparent", color: theme.text, borderColor: theme.borderStrong },
    danger: { ...base, background: theme.dangerSoft, color: theme.danger, borderColor: theme.border },
  };
  return <button style={{ ...styles[v], ...props.style }} {...props} />;
}

export function Card(props: React.HTMLAttributes<HTMLDivElement>) {
  return <div style={{ background: theme.panel, border: `1px solid ${theme.border}`, borderRadius: 10, ...props.style }} {...props} />;
}

export function Field(props: { label: string; children: React.ReactNode }) {
  return (
    <label style={{ display: "block", marginBottom: 10 }}>
      <div style={{ fontSize: 12, fontWeight: 600, color: theme.muted, marginBottom: 4 }}>{props.label}</div>
      {props.children}
    </label>
  );
}

export const inputStyle: React.CSSProperties = {
  width: "100%", boxSizing: "border-box", fontSize: 13, fontFamily: FONT,
  padding: "7px 9px", borderRadius: 6, border: `1px solid ${theme.borderStrong}`, background: "#fff", color: theme.text,
};

export function Badge(props: { children: React.ReactNode; color?: string }) {
  return (
    <span style={{
      display: "inline-block", fontSize: 11, fontWeight: 700, padding: "2px 8px", borderRadius: 99,
      background: props.color ?? theme.accentSoft, color: props.color ? "#fff" : theme.accent,
    }}>{props.children}</span>
  );
}

export function ErrorBanner(props: { msg: string | null }) {
  if (!props.msg) return null;
  return (
    <div style={{
      background: theme.dangerSoft, color: theme.danger, border: `1px solid #fecaca`,
      borderRadius: 8, padding: "10px 12px", fontSize: 13, margin: "8px 0",
    }}>{props.msg}</div>
  );
}

export function Loading(props: { msg?: string }) {
  return <div style={{ color: theme.muted, fontSize: 13, padding: 20, textAlign: "center" }}>{props.msg ?? "Carregando…"}</div>;
}
