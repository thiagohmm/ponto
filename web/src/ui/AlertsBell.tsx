import { useCallback, useEffect, useMemo, useRef, useState } from "react";
import { Link, useNavigate } from "react-router-dom";
import { api } from "../api";
import { useCompany } from "../Company";
import { ALERT_KIND_LABELS, type Alert, type AlertKind, type AlertsView } from "../types";

const SNOOZE_MS = 24 * 60 * 60 * 1000;

function snoozeKey(companyId: number) { return "ponto.alerts.snooze." + companyId; }

function readSnooze(companyId: number): Record<string, string> {
  try {
    const raw = localStorage.getItem(snoozeKey(companyId));
    const parsed = raw ? JSON.parse(raw) : {};
    if (parsed && typeof parsed === "object") return parsed as Record<string, string>;
  } catch { /* private browser */ }
  return {};
}

function writeSnooze(companyId: number, map: Record<string, string>) {
  try { localStorage.setItem(snoozeKey(companyId), JSON.stringify(map)); } catch { /* private browser */ }
}

/** Datas ISO (ou carimbo com espaço) viram Date; o resto volta null. */
function parseWhen(s: string): Date | null {
  if (!s) return null;
  const d = new Date(s.replace(" ", "T"));
  return Number.isNaN(d.getTime()) ? null : d;
}

/** "há 5 min", "há 2 h", "ontem", "03/12 14:20" — a mesma régua do dashboard. */
function relTime(d: Date, now = Date.now()): string {
  const diff = Math.max(0, now - d.getTime());
  const min = Math.floor(diff / 60000);
  if (min < 1) return "agora";
  if (min < 60) return "há " + min + " min";
  const h = Math.floor(min / 60);
  if (h < 24) return "há " + h + " h";
  const days = Math.floor(h / 24);
  if (days === 1) return "ontem";
  if (days < 7) return "há " + days + " d";
  const p = (n: number) => String(n).padStart(2, "0");
  return p(d.getDate()) + "/" + p(d.getMonth() + 1) + " " + p(d.getHours()) + ":" + p(d.getMinutes());
}

function relWhen(iso: string): string {
  const d = parseWhen(iso);
  return d ? relTime(d) : "";
}

/**
 * O sino da central de alertas: polled a cada minuto (pausado com a aba
 * oculta), agrupado por tipo na ordem do backend, com snooze de 24h por
 * alerta guardado no localStorage da empresa ativa.
 */
export function AlertsBell() {
  const { active } = useCompany();
  const nav = useNavigate();
  const companyId = active?.id ?? 0;
  const request = useRef(0);
  const [view, setView] = useState<AlertsView | null>(null);
  const [open, setOpen] = useState(false);
  const [err, setErr] = useState("");
  const [busy, setBusy] = useState(false);
  const [snoozed, setSnoozed] = useState<Record<string, string>>({});
  const boxRef = useRef<HTMLDivElement>(null);
  const bellRef = useRef<HTMLButtonElement>(null);

  const reload = useCallback(async () => {
    if (!companyId) return;
    const current = ++request.current;
    try {
      const v = await api.alerts();
      if (current !== request.current) return;
      setView(v);
      setErr("");
    } catch (e) {
      if (current === request.current) setErr(e instanceof Error ? e.message : "não carregou os alertas");
    }
  }, [companyId]);

  // Snooze por empresa; entradas expiradas são limpas na leitura.
  useEffect(() => {
    const map = readSnooze(companyId);
    const nowIso = new Date().toISOString();
    let dirty = false;
    for (const k of Object.keys(map)) {
      if (!(map[k] > nowIso)) { delete map[k]; dirty = true; }
    }
    if (dirty) writeSnooze(companyId, map);
    setSnoozed(map);
  }, [companyId]);

  // Poll de 60s; pausa com a aba oculta e recarrega ao voltar.
  useEffect(() => {
    if (!companyId) return;
    void reload();
    const timer = setInterval(() => { if (!document.hidden) void reload(); }, 60_000);
    const onVis = () => { if (!document.hidden) void reload(); };
    document.addEventListener("visibilitychange", onVis);
    return () => { clearInterval(timer); document.removeEventListener("visibilitychange", onVis); };
  }, [companyId, reload]);

  // Fecha com Escape e com clique fora do painel.
  useEffect(() => {
    if (!open) return;
    const onKey = (e: KeyboardEvent) => {
      if (e.key === "Escape") { setOpen(false); bellRef.current?.focus(); }
    };
    const onClick = (e: MouseEvent) => {
      if (boxRef.current && !boxRef.current.contains(e.target as Node)) setOpen(false);
    };
    document.addEventListener("keydown", onKey);
    document.addEventListener("mousedown", onClick);
    return () => {
      document.removeEventListener("keydown", onKey);
      document.removeEventListener("mousedown", onClick);
    };
  }, [open]);

  const visible = useMemo(() => {
    const nowIso = new Date().toISOString();
    return (view?.alerts ?? []).filter((a) => !(snoozed[a.key] && snoozed[a.key] > nowIso));
  }, [view, snoozed]);

  // A cor do sino acompanha a maior severidade presente.
  const worst = useMemo(() => {
    if (visible.some((a) => a.severity === "alta")) return "alta";
    if (visible.some((a) => a.severity === "media")) return "media";
    return visible.length > 0 ? "baixa" : "";
  }, [visible]);

  // Agrupa por tipo na ordem da tabela do backend.
  const groups = useMemo(() => {
    const by = new Map<AlertKind, Alert[]>();
    for (const a of visible) {
      const list = by.get(a.kind) ?? [];
      list.push(a);
      by.set(a.kind, list);
    }
    return ALERT_KIND_LABELS
      .map(({ id, label }) => ({ kind: id, label, items: by.get(id) ?? [] }))
      .filter((g) => g.items.length > 0);
  }, [visible]);

  const hasSync = visible.some((a) => a.kind === "sync-failed" || a.kind === "doc-pending");

  function snooze24h(key: string) {
    const next = { ...snoozed, [key]: new Date(Date.now() + SNOOZE_MS).toISOString() };
    setSnoozed(next);
    writeSnooze(companyId, next);
  }

  async function retrySync() {
    setBusy(true);
    try {
      await api.retryStorage();
      await reload();
    } catch (e) {
      setErr(e instanceof Error ? e.message : "não reenviou");
    } finally {
      setBusy(false);
    }
  }

  return (
    <div className="alerts-bell" ref={boxRef}>
      <button type="button" ref={bellRef} className={"btn alerts-bell-btn" + (open ? " on" : "")}
        aria-label="Alertas" aria-expanded={open} aria-haspopup="dialog"
        onClick={() => setOpen(!open)}>
        <svg viewBox="0 0 24 24" aria-hidden="true">
          <path d="M12 3a6 6 0 0 0-6 6v3.6l-1.7 3a1 1 0 0 0 .9 1.4h13.6a1 1 0 0 0 .9-1.4l-1.7-3V9a6 6 0 0 0-6-6zM10 19a2 2 0 0 0 4 0" />
        </svg>
        {visible.length > 0 && <span className={"alerts-badge " + worst}>{visible.length > 99 ? "99+" : visible.length}</span>}
      </button>
      {open && (
        <div className="alerts-panel card" role="dialog" aria-label="Central de alertas">
          <div className="alerts-panel-head">
            <b>Central de alertas</b>
            {hasSync && (
              <button type="button" className="btn" disabled={busy} onClick={() => void retrySync()}>
                {busy ? "Reenviando…" : "Tentar novamente"}
              </button>
            )}
          </div>
          {err && <p role="alert" className="err">{err}</p>}
          {groups.length === 0 && !err && <p className="muted alerts-empty">Nenhum alerta por aqui.</p>}
          {groups.map((g) => (
            <div key={g.kind} className="alert-group">
              <p className="alert-group-title">{g.label} <span className="muted">({g.items.length})</span></p>
              <ul className="alerts-list">
                {g.items.map((a) => (
                  <li key={a.key}>
                    <button type="button" className="alert-row"
                      onClick={() => { setOpen(false); nav(a.route); }}>
                      <span className={"alert-sev " + a.severity} aria-hidden="true" />
                      <span className="alert-row-main">
                        <span className="alert-row-title">{a.title}</span>
                        <span className="muted alert-row-detail">{a.detail}</span>
                      </span>
                      <span className="muted alert-row-when">{relWhen(a.when)}</span>
                    </button>
                    <button type="button" className="btn alerts-snooze"
                      onClick={() => snooze24h(a.key)}>Adiar 24h</button>
                  </li>
                ))}
              </ul>
            </div>
          ))}
          <div className="alerts-panel-foot">
            <Link to="/config" onClick={() => setOpen(false)}>Configurar limiares</Link>
          </div>
        </div>
      )}
    </div>
  );
}