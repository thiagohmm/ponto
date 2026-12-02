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
        display: "flex", alignItems: "center", gap: 12, padding: "8px 16px",
        background: "#fff", borderBottom: `1px solid ${theme.border}`, flexShrink: 0,
      }}>
        <div style={{ fontWeight: 800, fontSize: 16, color: theme.accent }}>◈ Ponto SQL</div>
        <div style={{ color: theme.muted, fontSize: 12 }}>
          cliente SQL local — Oracle · PostgreSQL · MySQL · SQL Server
        </div>
      </header>
      <main style={{
        flex: 1,
        padding: isWorkspace ? 0 : 16,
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
