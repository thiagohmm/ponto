import { useEffect, useState } from "react";
import { api } from "../api";
import { useCompany } from "../Company";
import { savedTema, setTema, type Tema } from "../theme";
import { BANK_PERIODS } from "../types";
import type { Company, Config } from "../types";
import { useConfirm } from "../ui/Confirm";

const TEMAS: { id: Tema; label: string }[] = [
  { id: "sistema", label: "Sistema" },
  { id: "claro", label: "Claro" },
  { id: "escuro", label: "Escuro" },
];

type Draft = { name: string; off: string; daily: string; bankPeriod: string; tolerance: string };

type AlertDraft = { ticketDays: string; cardStuckDays: string; blockDays: string };

function draftOf(c: Company): Draft {
  return { name: c.name, off: c.off, daily: c.daily, bankPeriod: c.bankPeriod, tolerance: c.tolerance };
}

export function ConfigPage() {
  const confirm = useConfirm();
  const { active, companies, reload, select } = useCompany();
  const [cfg, setCfg] = useState<Config | null>(null);
  const [who, setWho] = useState("");
  const [drafts, setDrafts] = useState<Record<number, Draft>>({});
  const [fresh, setFresh] = useState<Draft>({ name: "", off: "", daily: "", bankPeriod: "continuous", tolerance: "" });
  const [tema, setTemaState] = useState<Tema>(() => savedTema());
  const [alertDraft, setAlertDraft] = useState<AlertDraft>({ ticketDays: "7", cardStuckDays: "14", blockDays: "3" });
  const [alertMsg, setAlertMsg] = useState("");
  const [alertErr, setAlertErr] = useState("");
  const [msg, setMsg] = useState("");
  const [err, setErr] = useState("");
  const [busy, setBusy] = useState(false);

  useEffect(() => {
    api.config().then((c) => {
      setCfg(c);
      setWho(c.who);
    }).catch((e: unknown) => setErr(e instanceof Error ? e.message : "erro"));
  }, []);

  useEffect(() => {
    setDrafts((cur) => {
      const next: Record<number, Draft> = {};
      for (const c of companies) next[c.id] = cur[c.id] ?? draftOf(c);
      return next;
    });
  }, [companies]);

  // Limiares de alerta são por empresa: recarrega ao trocar a empresa em uso.
  useEffect(() => {
    if (!active?.id) return;
    let alive = true;
    api.alerts().then((v) => {
      if (!alive) return;
      setAlertDraft({
        ticketDays: String(v.settings.ticketDays),
        cardStuckDays: String(v.settings.cardStuckDays),
        blockDays: String(v.settings.blockDays),
      });
    }).catch(() => { /* o sino da barra reporta; a seção fica nos padrões */ });
    return () => { alive = false; };
  }, [active?.id]);

  async function saveAlerts() {
    const t = Number(alertDraft.ticketDays);
    const s = Number(alertDraft.cardStuckDays);
    const b = Number(alertDraft.blockDays);
    if (![t, s, b].every((n) => Number.isInteger(n) && n >= 1 && n <= 365)) {
      setAlertErr("limiares devem ser inteiros entre 1 e 365");
      return;
    }
    setBusy(true);
    setAlertErr("");
    setAlertMsg("");
    try {
      const saved = await api.saveAlertSettings({ ticketDays: t, cardStuckDays: s, blockDays: b });
      setAlertDraft({
        ticketDays: String(saved.ticketDays),
        cardStuckDays: String(saved.cardStuckDays),
        blockDays: String(saved.blockDays),
      });
      setAlertMsg("limiares salvos");
    } catch (e) {
      setAlertErr(e instanceof Error ? e.message : "não salvou");
    } finally {
      setBusy(false);
    }
  }

  function setDraft(id: number, patch: Partial<Draft>) {
    setDrafts((cur) => ({ ...cur, [id]: { ...cur[id], ...patch } }));
  }

  async function saveWho(vacuum = false) {
    setBusy(true);
    setErr("");
    setMsg("");
    try {
      const c = await api.saveConfig({ who, vacuum });
      setCfg(c);
      setMsg(vacuum ? "salvo e vacuum feito" : "salvo");
    } catch (e) {
      setErr(e instanceof Error ? e.message : "não salvou");
    } finally {
      setBusy(false);
    }
  }

  async function saveCompany(id: number) {
    const d = drafts[id];
    if (!d) return;
    setBusy(true);
    setErr("");
    setMsg("");
    try {
      await api.updateCompany(id, d);
      await reload();
      const c = await api.config();
      setCfg(c);
      setMsg("empresa salva");
    } catch (e) {
      setErr(e instanceof Error ? e.message : "não salvou");
    } finally {
      setBusy(false);
    }
  }

  async function addCompany() {
    const name = fresh.name.trim();
    if (!name) { setErr("nome da empresa"); return; }
    setBusy(true);
    setErr("");
    setMsg("");
    try {
      const c = await api.createCompany(fresh);
      setFresh({ name: "", off: "", daily: "", bankPeriod: "continuous", tolerance: "" });
      await reload();
      await select(c.id);
      setMsg("empresa criada");
    } catch (e) {
      setErr(e instanceof Error ? e.message : "não criou");
    } finally {
      setBusy(false);
    }
  }

  async function dropCompany(c: Company) {
    if (!(await confirm({
      title: "Apagar " + c.name,
      message: "Só some se não tiver ponto nem notas. A última empresa não sai.",
      ok: "Apagar",
      tone: "stamp",
    }))) return;
    setBusy(true);
    setErr("");
    setMsg("");
    try {
      await api.removeCompany(c.id);
      await reload();
      setMsg("empresa apagada");
    } catch (e) {
      setErr(e instanceof Error ? e.message : "não apagou");
    } finally {
      setBusy(false);
    }
  }

  if (!cfg && !err) return <p className="muted">carregando…</p>;

  return (
    <div className="card">
      <h2>Preferências do espaço de trabalho</h2>
      {err && <p role="alert" className="err">{err}</p>}
      {msg && <p role="status" className="ok">{msg}</p>}
      {cfg && (
        <>
          <h3>Perfil</h3>
          <div className="form" style={{ marginTop: 12 }}>
            <label>Nome
              <input value={who} onChange={(e) => setWho(e.target.value)} />
            </label>
          </div>
          <div className="row" style={{ marginTop: 16 }}>
            <button className="btn primary" disabled={busy} onClick={() => void saveWho(false)}>Salvar</button>

          </div>

          <h3 style={{ marginTop: 28 }}>Empresas</h3>
          <p className="muted">jornada, folgas e banco de horas são de cada empresa</p>
          {companies.map((c) => {
            const d = drafts[c.id] ?? draftOf(c);
            const on = active?.id === c.id;
            return (
              <div key={c.id} className={"company-card" + (on ? " on" : "")}>
                <div className="form">
                  <label>Nome
                    <input value={d.name} onChange={(e) => setDraft(c.id, { name: e.target.value })} />
                  </label>
                  <label>Horas por dia
                    <input type="number" min={0.5} max={24} step={0.25} value={d.daily}
                      onChange={(e) => setDraft(c.id, { daily: e.target.value })} placeholder="8" />
                  </label>
                  <label className="span2">Período do banco de horas
                    <select value={d.bankPeriod} onChange={(e) => setDraft(c.id, { bankPeriod: e.target.value })}>
                      {BANK_PERIODS.map((p) => <option key={p.id} value={p.id}>{p.label}</option>)}
                    </select>
                    <span className="muted">{BANK_PERIODS.find((p) => p.id === d.bankPeriod)?.help}</span>
                  </label>
                  <label>Tolerância (min)
                    <input type="number" min={0} max={1440} step={1} value={d.tolerance}
                      onChange={(e) => setDraft(c.id, { tolerance: e.target.value })} placeholder="5" />
                  </label>
                  <label className="span2">Folgas próprias (espaço, vírgula ou ;)
                    <input value={d.off} onChange={(e) => setDraft(c.id, { off: e.target.value })}
                      placeholder="27/10/2026 31/12" />
                  </label>
                </div>
                <div className="row" style={{ marginTop: 12 }}>
                  {!on && <button className="btn" disabled={busy} onClick={() => void select(c.id)}>Usar</button>}
                  {on && <span className="ok">em uso</span>}
                  <button className="btn primary" disabled={busy} onClick={() => void saveCompany(c.id)}>Salvar</button>
                  <button className="btn danger" disabled={busy} onClick={() => void dropCompany(c)}>Apagar</button>
                </div>
              </div>
            );
          })}
          <div className="company-card">
            <p className="muted" style={{ marginTop: 0 }}>Nova empresa</p>
            <div className="form">
              <label>Nome
                <input value={fresh.name} onChange={(e) => setFresh({ ...fresh, name: e.target.value })} />
              </label>
              <label>Horas por dia
                <input type="number" min={0.5} max={24} step={0.25} value={fresh.daily}
                  onChange={(e) => setFresh({ ...fresh, daily: e.target.value })} placeholder="8" />
              </label>
              <label className="span2">Período do banco de horas
                <select value={fresh.bankPeriod} onChange={(e) => setFresh({ ...fresh, bankPeriod: e.target.value })}>
                  {BANK_PERIODS.map((p) => <option key={p.id} value={p.id}>{p.label}</option>)}
                </select>
                <span className="muted">{BANK_PERIODS.find((p) => p.id === fresh.bankPeriod)?.help}</span>
              </label>
              <label>Tolerância (min)
                <input type="number" min={0} max={1440} step={1} value={fresh.tolerance}
                  onChange={(e) => setFresh({ ...fresh, tolerance: e.target.value })} placeholder="5" />
              </label>
              <label className="span2">Folgas próprias
                <input value={fresh.off} onChange={(e) => setFresh({ ...fresh, off: e.target.value })}
                  placeholder="27/10/2026 31/12" />
              </label>
            </div>
            <div className="row" style={{ marginTop: 12 }}>
              <button className="btn primary" disabled={busy} onClick={() => void addCompany()}>Cadastrar</button>
            </div>
          </div>

          {cfg.nextOff.length > 0 && (
            <div style={{ marginTop: 16 }}>
              <p className="muted">próximos dias de folha (empresa em uso)</p>
              {cfg.nextOff.map((s) => <p key={s} className="warn">{s}</p>)}
            </div>
          )}

          <h3 style={{ marginTop: 28 }}>Alertas</h3>
          <p className="muted">quando a central de alertas avisa — limiares em dias da empresa em uso</p>
          <div className="form" style={{ marginTop: 12 }}>
            <label>Chamado aberto há mais de (dias)
              <input type="number" min={1} max={365} value={alertDraft.ticketDays}
                onChange={(e) => setAlertDraft({ ...alertDraft, ticketDays: e.target.value })} />
            </label>
            <label>Cartão sem atualização há (dias)
              <input type="number" min={1} max={365} value={alertDraft.cardStuckDays}
                onChange={(e) => setAlertDraft({ ...alertDraft, cardStuckDays: e.target.value })} />
            </label>
            <label>Bloqueio aberto há (dias)
              <input type="number" min={1} max={365} value={alertDraft.blockDays}
                onChange={(e) => setAlertDraft({ ...alertDraft, blockDays: e.target.value })} />
            </label>
          </div>
          {alertErr && <p role="alert" className="err">{alertErr}</p>}
          {alertMsg && <p role="status" className="ok">{alertMsg}</p>}
          <div className="row" style={{ marginTop: 12 }}>
            <button className="btn primary" disabled={busy} onClick={() => void saveAlerts()}>Salvar limiares</button>
          </div>

          <div className="row" style={{ marginTop: 16 }}>
            <h3>Aparência</h3>
            <div className="seg">
              {TEMAS.map((t) => (
                <button key={t.id}
                  className={tema === t.id ? "on" : ""}
                  onClick={() => { setTemaState(t.id); setTema(t.id); }}>
                  {t.label}
                </button>
              ))}
            </div>
          </div>
          <details className="maintenance"><summary>Manutenção</summary><p className="muted">Otimize o espaço do banco de dados sem remover registros.</p>          <p className="muted">banco {cfg.db}</p>
          <p className="muted">{cfg.records} registros · {cfg.from} … {cfg.to} · java {cfg.java} · postgres {cfg.postgres}</p>
          <p className={cfg.storage ? "ok" : "warn"}>
            arquivos das notas: {cfg.storage ? "armazenamento S3 respondendo" : "armazenamento indisponível"}
          </p>
<p className="muted">Limite por arquivo: {cfg.uploadMib} MiB · {cfg.pendingObjects} operação(ões) pendente(s).</p>
          {cfg.pendingObjects > 0 && <button className="btn" disabled={busy} onClick={async () => {
            setBusy(true); setErr("");
            try { await api.retryStorage(); setMsg("Nova tentativa de envio e limpeza agendada."); setCfg(await api.config()); }
            catch (e) { setErr(String(e)); } finally { setBusy(false); }
          }}>Tentar operações pendentes novamente</button>}
<button className="btn" disabled={busy} onClick={() => void saveWho(true)}>Otimizar banco de dados</button></details>
        </>
      )}
    </div>
  );
}
