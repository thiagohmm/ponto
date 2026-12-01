import { useState } from "react";
import { Editor } from "./screens/Editor";
import type { View } from "./screens/Editor";
import { theme } from "./ui";

export function App() {
  const [view, setView] = useState<View>({ kind: "connections" });

  return (
    <div style={{ minHeight: "100vh", background: theme.bg, display: "flex", flexDirection: "column" }}>
      <header style={{
        display: "flex", alignItems: "center", gap: 12, padding: "10px 20px",
        background: "#fff", borderBottom: `1px solid ${theme.border}`,
      }}>
        <div style={{ fontWeight: 800, fontSize: 18, color: theme.accent }}>◈ Ponto SQL</div>
        <div style={{ color: theme.muted, fontSize: 12 }}>cliente SQL local — Oracle · PostgreSQL · MySQL · SQL Server</div>
      </header>
      <main style={{ flex: 1, padding: 16, overflow: "hidden", display: "flex", flexDirection: "column" }}>
        <Editor
          view={view}
          goConnections={() => setView({ kind: "connections" })}
          openEditor={connId => setView({ kind: "editor", connId })}
          openTable={(connId, schema, table, tableType) => setView({ kind: "table", connId, schema, table, tableType })}
        />
      </main>
    </div>
  );
}
