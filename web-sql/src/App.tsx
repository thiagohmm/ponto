import { useCallback, useEffect, useState } from "react";
import { Editor } from "./screens/Editor";
import type { View } from "./screens/Editor";
import { theme } from "./ui";
import { SyncDialog } from "./SyncDialog";
import { apiRemoteConfig, apiRemotePull } from "./api";

export function App() {
  const [view, setView] = useState<View>({ kind: "connections" });
  const isWorkspace = view.kind === "workspace";
  const [syncOpen, setSyncOpen] = useState(false);
  const [syncRefreshKey, setSyncRefreshKey] = useState(0);
  

  const bootstrap = useCallback(async () => {
    try {
      const cfg = await apiRemoteConfig();
      if (cfg.configured) {
        const data = await apiRemotePull();
        if (data?.revision) 
        setSyncRefreshKey(k => k + 1);
      }
    } catch (e: any) {
      console.debug("sync pull:", e.message);
    }
  }, []);

  useEffect(() => {
    bootstrap();
  }, [bootstrap]);

  useEffect(() => {
    if (!document.hidden) bootstrap();
  }, [bootstrap]);

  useEffect(() => {
    const t = setInterval(() => {
      if (!document.hidden) bootstrap();
    }, 2000);
    return () => clearInterval(t);
  }, [bootstrap]);

  return (
    <div style={{ height: "100vh", background: theme.bg, display: "flex", flexDirection: "column", overflow: "hidden" }}>
      <header style={{
        display: "flex", alignItems: "center", gap: 12, padding: "8px 18px",
        background: "#ffffff",
        borderBottom: "1px solid #e5e5ea", flexShrink: 0,
        boxShadow: "0 1px 3px rgba(0,0,0,.05)",
      }}>
        <div style={{ display: "flex", alignItems: "center", gap: 10 }}>
          <svg width="34" height="34" viewBox="0 0 40 40" aria-hidden="true" style={{ borderRadius: 9, boxShadow: "0 1px 3px rgba(0,0,0,.18)" }}>
            <rect width="40" height="40" rx="11" fill="#1d1d1f" />
            <circle cx="20" cy="20" r="12.5" fill="none" stroke="#e8e8ed" strokeWidth="2.25" />
            <g stroke="#e8e8ed" strokeLinecap="round">
              <path d="M20 9.2v2.2M20 28.6v2.2M9.2 20h2.2M28.6 20h2.2" strokeWidth="1.8" />
              <path d="M12.4 12.4l1.5 1.5M26.1 26.1l1.5 1.5M26.1 12.4l-1.5 1.5M13.9 26.1l-1.5 1.5" strokeWidth="1.4" opacity=".55" />
            </g>
            <line x1="20" y1="20" x2="20" y2="11.5" stroke="#e8e8ed" strokeWidth="2.2" strokeLinecap="round" />
            <line x1="20" y1="20" x2="26.2" y2="23.6" stroke="#ff3b30" strokeWidth="2.2" strokeLinecap="round" />
            <circle cx="20" cy="20" r="2.1" fill="#ff3b30" />
          </svg>
          <div>
            <div style={{ fontWeight: 800, fontSize: 16, color: "#1d1d1f", letterSpacing: -0.2, lineHeight: 1.1 }}>Ponto SQL</div>
            <div style={{ color: "#6e6e73", fontSize: 10.5, letterSpacing: 0.6, textTransform: "uppercase" }}>Banco de dados</div>
          </div>
        </div>
        <div style={{ flex: 1 }} />
        <button
          onClick={() => setSyncOpen(true)}
          title="Sincronizar conexões com o Ponto"
          aria-label="Sincronizar conexões com o Ponto"
          style={{
            display: "flex", alignItems: "center", gap: 6,
            fontSize: 12, fontWeight: 600, color: theme.muted,
            background: "#f5f5f7", border: "1px solid #e5e5ea",
            borderRadius: 8, padding: "5px 12px", cursor: "pointer",
          }}
        >
          ☁ Sync
        </button>
        <div style={{ display: "flex", gap: 6 }}>
          {["Oracle", "PostgreSQL", "MySQL", "SQL Server"].map(db => (
            <span key={db} style={{
              fontSize: 10.5, fontWeight: 600, color: "#6e6e73", background: "#f5f5f7",
              border: "1px solid #e5e5ea", borderRadius: 99, padding: "3px 10px", letterSpacing: 0.3,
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
          syncRefreshKey={syncRefreshKey}
        />
      </main>
      <SyncDialog open={syncOpen} onClose={() => setSyncOpen(false)} onSynced={() => setSyncRefreshKey(k => k + 1)} />
    </div>
  );
}
