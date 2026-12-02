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
        background: "linear-gradient(135deg, #1e1b4b 0%, #312e81 55%, #1d4ed8 130%)",
        borderBottom: "1px solid #312e81", flexShrink: 0,
        boxShadow: "0 2px 12px rgba(30,27,75,.35)",
      }}>
        <div style={{ display: "flex", alignItems: "center", gap: 10 }}>
          <div style={{
            width: 34, height: 34, borderRadius: 9, display: "flex", alignItems: "center", justifyContent: "center",
            background: "linear-gradient(135deg, #818cf8, #38bdf8)",
            boxShadow: "0 2px 8px rgba(129,140,248,.5)",
            fontSize: 18, fontWeight: 800, color: "#fff",
          }}>◈</div>
          <div>
            <div style={{ fontWeight: 800, fontSize: 16, color: "#fff", letterSpacing: 0.2, lineHeight: 1.1 }}>Ponto SQL</div>
            <div style={{ color: "#a5b4fc", fontSize: 10.5, letterSpacing: 0.6, textTransform: "uppercase" }}>Banco de dados</div>
          </div>
        </div>
        <div style={{ flex: 1 }} />
        <div style={{ display: "flex", gap: 8 }}>
          {["Oracle", "PostgreSQL", "MySQL", "SQL Server"].map(db => (
            <span key={db} style={{
              fontSize: 10.5, fontWeight: 600, color: "#c7d2fe", background: "rgba(255,255,255,.08)",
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
