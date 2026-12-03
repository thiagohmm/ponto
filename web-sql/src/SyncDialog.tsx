import { useEffect, useState } from "react";
import { apiRemoteConfig, apiRemoteSave, apiRemotePull, apiRemotePush } from "./api";
import type { RemoteSyncConfig } from "./api";
import { theme, Btn, Field, inputStyle, ErrorBanner } from "./ui";

interface Props {
  open: boolean;
  onClose: () => void;
  onSynced?: () => void;
}

export function SyncDialog({ open, onClose, onSynced }: Props) {
  const [cfg, setCfg] = useState<RemoteSyncConfig | null>(null);
  const [url, setUrl] = useState("");
  const [user, setUser] = useState("");
  const [password, setPassword] = useState("");
  const [companyId, setCompanyId] = useState(1);
  const [enabled, setEnabled] = useState(true);
  const [busy, setBusy] = useState(false);
  const [err, setErr] = useState<string | null>(null);
  const [msg, setMsg] = useState<string | null>(null);

  useEffect(() => {
    if (!open) return;
    setBusy(false);
    setErr(null);
    setMsg(null);
    apiRemoteConfig().then(c => {
      setCfg(c);
      setUrl(c.url);
      setUser(c.user);
      setPassword("");
      setCompanyId(c.companyId);
      setEnabled(c.enabled);
    }).catch(e => setErr(e.message));
  }, [open]);

  const save = async () => {
    setBusy(true); setErr(null); setMsg(null);
    try {
      const result = await apiRemoteSave({ url, user, password, companyId, enabled });
      setCfg(result);
      setMsg("Configuração salva.");
      if (onSynced) onSynced();
    } catch (e: any) { setErr(e.message); }
    setBusy(false);
  };

  const pull = async () => {
    setBusy(true); setErr(null); setMsg(null);
    try {
      const result = await apiRemotePull();
      setMsg(`Baixado — ${result.connections?.length ?? 0} conexão(ões) sincronizada(s).`);
      if (onSynced) onSynced();
    } catch (e: any) { setErr(e.message); }
    setBusy(false);
  };

  const push = async () => {
    setBusy(true); setErr(null); setMsg(null);
    try {
      await apiRemotePush();
      setMsg("Sincronizado com o servidor.");
      if (onSynced) onSynced();
    } catch (e: any) { setErr(e.message); }
    setBusy(false);
  };

  if (!open) return null;

  return (
    <div className="modal-overlay" onClick={onClose}>
      <div
        className="modal-card"
        role="dialog"
        aria-modal="true"
        aria-label="Sincronização com o Ponto"
        onClick={e => e.stopPropagation()}
        style={{ width: "100%", maxWidth: 520, margin: "0 auto" }}
      >
        <div className="modal-head">
          <div className="modal-sub">
            Sincronização com o Ponto
            {cfg?.configured && <span style={{ color: theme.ok, marginLeft: 8 }}>● Configurado</span>}
          </div>
          <button className="modal-close" onClick={onClose} title="Fechar" aria-label="Fechar">✕</button>
        </div>
        <div className="modal-body">
          <ErrorBanner msg={err} />
          {msg && (
            <div style={{
              fontSize: 12, padding: "8px 12px", borderRadius: 6, marginBottom: 12,
              background: theme.okSoft, color: theme.ok,
            }}>
              {msg}
            </div>
          )}
          <div style={{ display: "grid", gap: 12 }}>
            <Field label="URL do Ponto">
              <input type="text" value={url} onChange={e => setUrl(e.target.value)} placeholder="https://ponto.example.com" style={inputStyle} />
            </Field>
            <Field label="Usuário">
              <input type="text" value={user} onChange={e => setUser(e.target.value)} placeholder="admin" style={inputStyle} autoComplete="username" />
            </Field>
            <Field label="Senha">
              <input
                type="password"
                value={password}
                onChange={e => setPassword(e.target.value)}
                placeholder={cfg?.hasPassword ? "•••••••• (inalterada)" : "senha"}
                style={inputStyle}
                autoComplete="current-password"
              />
            </Field>
            <Field label="Empresa (ID)">
              <input type="number" min={1} value={companyId} onChange={e => setCompanyId(Number(e.target.value))} style={inputStyle} />
            </Field>
            <label style={{ display: "flex", alignItems: "center", gap: 8, fontSize: 13, color: theme.text, cursor: "pointer" }}>
              <input type="checkbox" checked={enabled} onChange={e => setEnabled(e.target.checked)} style={{ accentColor: theme.accent }} />
              Ativar sincronização automática
            </label>
            {cfg?.configPath && (
              <div style={{ fontSize: 11, color: theme.muted, fontFamily: "monospace" }}>
                Config: {cfg.configPath}
              </div>
            )}
          </div>
        </div>
        <div className="modal-foot">
          <Btn variant="ghost" onClick={onClose}>Fechar</Btn>
          <div style={{ flex: 1 }} />
          <Btn variant="soft" disabled={busy} onClick={pull}>Baixar</Btn>
          <Btn variant="primary" disabled={busy} onClick={push}>Enviar</Btn>
          <Btn variant="primary" disabled={busy} onClick={save}>{busy ? "…" : "Salvar"}</Btn>
        </div>
      </div>
    </div>
  );
}
