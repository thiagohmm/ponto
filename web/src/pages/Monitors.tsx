import { useEffect, useMemo, useState } from "react";
import { api } from "../api";
import type { Monitor, MonitorRun, MonitorSave, MonitorStatus } from "../types";

const META: Record<MonitorStatus, { label: string; color: string }> = {
  PENDING: { label: "Pendente", color: "#8e8e93" },
  HEALTHY: { label: "Saudável", color: "var(--ok)" },
  DEGRADED: { label: "Degradado", color: "#e6a700" },
  DOWN: { label: "Indisponível", color: "var(--stamp)" },
  PAUSED: { label: "Pausado", color: "#8e8e93" },
};

function fmt(d: string | null | undefined) {
  if (!d) return "—";
  const dt = new Date(d);
  return isNaN(dt.getTime()) ? "—" : dt.toLocaleString("pt-BR", { day: "2-digit", month: "2-digit", hour: "2-digit", minute: "2-digit" });
}

function Chart({ runs }: { runs: MonitorRun[] }) {
  const pts = useMemo(() => [...runs].reverse().slice(-30), [runs]);
  if (pts.length < 2) return <p className="muted">Sem dados suficientes para o gráfico.</p>;
  const max = Math.max(...pts.map((r) => r.latencyMs), 1);
  const w = 320, h = 70;
  const d = pts.map((r, i) => `${i === 0 ? "M" : "L"}${((i / (pts.length - 1)) * w).toFixed(1)},${(h - (r.latencyMs / max) * (h - 8) - 4).toFixed(1)}`).join(" ");
  return (
    <svg viewBox={`0 0 ${w} ${h}`} width="100%" height={h} role="img" aria-label="Latência recente">
      <path d={d} fill="none" stroke="var(--accent)" strokeWidth="2" />
      {pts.map((r, i) => <circle key={r.id} cx={(i / (pts.length - 1)) * w} cy={h - (r.latencyMs / max) * (h - 8) - 4} r="2.5" fill={r.ok ? "var(--ok)" : "var(--stamp)"} />)}
    </svg>
  );
}

const EMPTY: MonitorSave = { name: "", requestId: "", environmentId: "", intervalSeconds: 60, timeoutSeconds: 30, expectedStatus: 200, maxLatencyMs: 0, failureThreshold: 3, jsonPath: "", jsonExpected: "" };

export function MonitorsPage() {
  const [monitors, setMonitors] = useState<Monitor[]>([]);
  const [requests, setRequests] = useState<{ id: string; label: string }[]>([]);
  const [form, setForm] = useState<MonitorSave>(EMPTY);
  const [editing, setEditing] = useState<number | null>(null);
  const [selected, setSelected] = useState<number | null>(null);
  const [history, setHistory] = useState<MonitorRun[]>([]);
  const [error, setError] = useState("");

  const load = async () => {
    try { setMonitors((await api.monitors()).monitors); } catch (e) { setError(String(e)); }
  };
  useEffect(() => { load(); const t = setInterval(load, 15000); return () => clearInterval(t); }, []);
  useEffect(() => {
    api.httpClientCollection().then((c) => {
      const items = (c.items as { id?: string; name?: string; method?: string; url?: string }[]) ?? [];
      setRequests(items.filter((i) => i.id).map((i) => ({ id: i.id!, label: `${i.method ?? "GET"} ${i.name ?? i.url ?? i.id}` })));
    }).catch(() => setRequests([]));
  }, []);
  useEffect(() => {
    if (selected == null) return;
    api.monitorHistory(selected, 24, 100).then((r) => setHistory(r.history)).catch(() => setHistory([]));
  }, [selected, monitors]);

  async function save(e: React.FormEvent) {
    e.preventDefault(); setError("");
    try {
      if (editing == null) await api.createMonitor(form); else await api.updateMonitor(editing, form);
      setForm(EMPTY); setEditing(null); load();
    } catch (err) { setError(String(err)); }
  }
  const set = (k: keyof MonitorSave) => (e: React.ChangeEvent<HTMLInputElement | HTMLSelectElement>) => setForm((f) => ({ ...f, [k]: e.target.type === "number" ? Number(e.target.value) : e.target.value }));
  const edit = (m: Monitor) => { setEditing(m.id); setForm({ name: m.name, requestId: m.requestId, environmentId: m.environmentId, intervalSeconds: m.intervalSeconds, timeoutSeconds: m.timeoutSeconds, expectedStatus: m.expectedStatus, maxLatencyMs: m.maxLatencyMs, failureThreshold: m.failureThreshold, jsonPath: m.jsonPath, jsonExpected: m.jsonExpected }); };

  return (
    <div>
      <h1>Monitores</h1>
      <p className="muted">Disponibilidade verificada no servidor, mesmo com o navegador fechado.</p>
      {error && <p role="alert">{error}</p>}
      <form className="card" onSubmit={save} style={{ display: "grid", gap: 8, maxWidth: 720 }}>
        <h2>{editing == null ? "Novo monitor" : "Editar monitor"}</h2>
        <label>Nome <input value={form.name} onChange={set("name")} required /></label>
        <label>Requisição <select value={form.requestId} onChange={set("requestId")} required><option value="">Selecione…</option>{requests.map((r) => <option key={r.id} value={r.id}>{r.label}</option>)}</select></label>
        <label>Ambiente (id, opcional) <input value={form.environmentId} onChange={set("environmentId")} /></label>
        <label>Intervalo (s) <input type="number" min={5} max={86400} value={form.intervalSeconds} onChange={set("intervalSeconds")} /></label>
        <label>Timeout (s) <input type="number" min={1} max={300} value={form.timeoutSeconds} onChange={set("timeoutSeconds")} /></label>
        <label>Status esperado <input type="number" min={100} max={599} value={form.expectedStatus} onChange={set("expectedStatus")} /></label>
        <label>Máx. latência (ms, 0 = sem limite) <input type="number" min={0} value={form.maxLatencyMs} onChange={set("maxLatencyMs")} /></label>
        <label>Falhas consecutivas p/ DOWN <input type="number" min={1} max={20} value={form.failureThreshold} onChange={set("failureThreshold")} /></label>
        <label>Campo JSON (ex.: data.status) <input value={form.jsonPath} onChange={set("jsonPath")} /></label>
        <label>Valor esperado <input value={form.jsonExpected} onChange={set("jsonExpected")} /></label>
        <div><button className="btn primary" type="submit">Salvar</button> {editing != null && <button className="btn" type="button" onClick={() => { setEditing(null); setForm(EMPTY); }}>Cancelar</button>}</div>
      </form>

      <div style={{ display: "grid", gap: 12, marginTop: 16 }}>
        {monitors.map((m) => (
          <article key={m.id} className="card">
            <header style={{ display: "flex", gap: 10, alignItems: "center", flexWrap: "wrap" }}>
              <span aria-label={META[m.status].label} style={{ width: 12, height: 12, borderRadius: "50%", background: META[m.status].color, display: "inline-block" }} />
              <strong>{m.name}</strong><span>{META[m.status].label}</span>
              <span className="muted">Última: {fmt(m.lastRunAt)} · Próxima: {fmt(m.nextRunAt)}</span>
              <span className="muted">24h: {m.stats24h ? `${m.stats24h.availabilityPercent}% (${m.stats24h.ok}/${m.stats24h.total}) · média ${m.stats24h.avgLatencyMs} ms · P95 ${m.stats24h.p95LatencyMs} ms` : "sem histórico"}</span>
              <span style={{ marginLeft: "auto", display: "flex", gap: 6, flexWrap: "wrap" }}>
                <button className="btn" onClick={() => api.runMonitor(m.id).then(load).catch((e) => setError(String(e)))}>Executar</button>
                {m.status === "PAUSED" ? <button className="btn" onClick={() => api.resumeMonitor(m.id).then(load)}>Retomar</button> : <button className="btn" onClick={() => api.pauseMonitor(m.id).then(load)}>Pausar</button>}
                <button className="btn" onClick={() => edit(m)}>Editar</button>
                <button className="btn danger" onClick={() => confirm("Excluir monitor?") && api.deleteMonitor(m.id).then(load)}>Excluir</button>
                <button className="btn" onClick={() => setSelected(selected === m.id ? null : m.id)}>{selected === m.id ? "Fechar" : "Histórico"}</button>
              </span>
            </header>
            {selected === m.id && (
              <div>
                <Chart runs={history.length ? history : (m.recent ?? [])} />
                <h3>Histórico / incidentes</h3>
                <ul>{(history.length ? history : (m.recent ?? [])).map((r) => <li key={r.id}>{fmt(r.executedAt)} — {r.httpStatus ?? "erro"} · {r.latencyMs} ms · {r.ok ? "OK" : "falha"}{r.validationSkipped ? "" : ` · validação ${r.validationPassed ? "OK" : "falhou"}`}{r.error ? ` · ${r.error}` : ""}</li>)}</ul>
              </div>
            )}
          </article>
        ))}
        {monitors.length === 0 && <p className="muted">Nenhum monitor ainda. Crie um a partir de uma requisição da collection.</p>}
      </div>
    </div>
  );
}
