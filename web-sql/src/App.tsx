import { useState } from "react";
import { Editor } from "./screens/Editor";
import type { View } from "./screens/Editor";
import { theme } from "./ui";

export function App() {
  const [view, setView] = useState<View>({ kind: "connections" });
  const isWorkspace = view.kind === "workspace";

  return (
    <div style={{ height: "100vh", background: theme.bg, display: "flex", flexDirection: "column", overflow: "hidden" }}>
      <header style={{
        display: "flex", alignItems: "center", gap: 14, padding: "10px 18px",
        background: "linear-gradient(135deg, #0a1f44 0%, #14367a 55%, #1450b4 125%)",
        borderBottom: "1px solid #0a1f44", flexShrink: 0,
        boxShadow: "0 2px 12px rgba(10,31,68,.4)",
      }}>
        <div style={{ display: "flex", alignItems: "center", gap: 10 }}>
          <div style={{
            width: 34, height: 34, borderRadius: 9, display: "flex", alignItems: "center", justifyContent: "center",
            background: "linear-gradient(135deg, #5ac8fa, #007aff)",
            boxShadow: "0 2px 8px rgba(0,122,255,.5)",
            fontSize: 18, fontWeight: 800, color: "#fff",
          }}>◈</div>
          <div>
            <div style={{ fontWeight: 800, fontSize: 16, color: "#fff", letterSpacing: 0.2, lineHeight: 1.1 }}>Ponto SQL</div>
            <div style={{ color: "#9db8f5", fontSize: 10.5, letterSpacing: 0.6, textTransform: "uppercase" }}>Banco de dados</div>
          </div>
        </div>
        <div style={{ flex: 1 }} />
        <div style={{ display: "flex", gap: 8 }}>
          {["Oracle", "PostgreSQL", "MySQL", "SQL Server"].map(db => (
            <span key={db} style={{
              fontSize: 10.5, fontWeight: 600, color: "#c9d7f9", background: "rgba(255,255,255,.08)",
              border: "1px solid rgba(255,255,255,.14)", borderRadius: 99, padding: "3px 10px", letterSpacing: 0.3,
            }}>{db}</span>
          ))}
        </div>
      </header>
      <main style={{
        flex: 1,
        padding: isWorkspace ? 0 : 20,
        overflow: "hidden",
        display: "flex",
        flexDirection: "column",
        minHeight: 0,
      }}>
        <Editor
          view={view}
          goConnections={() => setView({ kind: "connections" })}
          openWorkspace={connId => setView({ kind: "workspace", connId })}
        />
      </main>
    </div>
  );
}
