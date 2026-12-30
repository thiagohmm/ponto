import { useMemo } from "react";
import { Link } from "react-router-dom";
import { Bars } from "../ui/Bars";
import { useDashboard, type DashboardActivity } from "./useDashboard";
import type { Bank, Home } from "../types";

function otVal(mins: number): string {
  const a = Math.abs(mins);
  const hm = Math.floor(a / 60) + ":" + String(a % 60).padStart(2, "0");
  return (mins > 0 ? "+" : mins < 0 ? "-" : "") + hm;
}

function hm(mins: number): string {
  const a = Math.abs(mins);
  return Math.floor(a / 60) + ":" + String(a % 60).padStart(2, "0");
}

/** "há 5 min", "há 2 h", "03/12 14:20". */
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

const KIND_META: Record<DashboardActivity["kind"], { label: string; color: string }> = {
  ponto: { label: "Batida", color: "var(--accent)" },
  tarefa: { label: "Tarefa", color: "#8e8e93" },
  bloqueio: { label: "Bloqueio", color: "var(--stamp)" },
  nota: { label: "Nota", color: "var(--ok)" },
};

function Kpi({ label, value, sub, tone, to }: { label: string; value: string; sub: string; tone?: "pos" | "neg" | "warn"; to?: string }) {
  const inner = (
    <>
      <span className="dash-kpi-label">{label}</span>
      <b className={"dash-kpi-value" + (tone ? " " + tone : "")}>{value}</b>
      <span className="dash-kpi-sub">{sub}</span>
    </>
  );
  return to ? (
    <Link className={"dash-kpi" + (tone ? " " + tone : "")} to={to}>{inner}</Link>
  ) : (
    <div className={"dash-kpi" + (tone ? " " + tone : "")}>{inner}</div>
  );
}

export function Dashboard({ home, bank }: { home: Home | null; bank: Bank | null }) {
  const d = useDashboard(home, bank);

  const todayIso = useMemo(() => {
    const t = new Date();
    return t.getFullYear() + "-" + String(t.getMonth() + 1).padStart(2, "0") + "-" + String(t.getDate()).padStart(2, "0");
  }, []);
  const todayMins = useMemo(() => bank?.days.find((x) => x.diaIso === todayIso)?.mins ?? 0, [bank, todayIso]);
  const dailyMins = bank?.dailyMins ?? 0;

  const cumulativeBars = useMemo(() => d.cumulative.map((c) => ({
    value: c.saldo,
    label: c.label,
    color: c.saldo < 0 ? "#ff3b30" : "#34c759",
    tip: c.label + " · " + otVal(c.saldo),
  })), [d.cumulative]);

  const weekBars = useMemo(() => d.weekBars.map((w) => ({
    value: w.hours,
    label: w.label,
    color: "#007aff",
    tip: w.label + " · " + w.hours.toFixed(1) + " h",
  })), [d.weekBars]);

  const columnBars = useMemo(() => d.columnBars.map((c) => ({
    value: c.count,
    label: c.label.length > 12 ? c.label.slice(0, 11) + "…" : c.label,
    color: "#007aff",
    tip: c.label + " · " + c.count + " cartão(ões)",
  })), [d.columnBars]);

  const blockBars = useMemo(() => d.blockBars.map((b) => ({
    value: b.count,
    label: b.label.length > 14 ? b.label.slice(0, 13) + "…" : b.label,
    color: "#ff9f0a",
    tip: b.label + " · " + b.count,
  })), [d.blockBars]);

  const saldoMins = home?.saldoMins ?? bank?.saldoMins ?? 0;
  const saldoTone = saldoMins > 0 ? "pos" : saldoMins < 0 ? "neg" : undefined;
  const forecastTone = d.forecastMins > 0 ? "pos" : d.forecastMins < 0 ? "neg" : undefined;

  // Bank accumulation period: the continuous bank never resets ("saldo do
  // banco"); fixed periods reset per calendar block ("saldo do bloco set/26").
  const periodId = bank?.period ?? home?.bankPeriod ?? "";
  const blockLabel = bank?.blockLabel ?? home?.bankBlockLabel ?? "";
  const continuous = periodId === "continuous";
  const saldoLabel = continuous ? "Saldo do banco"
    : blockLabel ? "Saldo do bloco " + blockLabel
    : "Saldo do mês";
  const cumTitle = continuous ? "Saldo acumulado do banco"
    : blockLabel ? "Saldo acumulado do bloco " + blockLabel
    : "Saldo acumulado do mês";

  return (
    <section className="dash" aria-label="Dashboard unificado">
      <div className="dash-kpis">
        <Kpi label="Horas trabalhadas" value={home ? home.monthHours + " h" : "—"} sub={home?.monthLabel ?? "neste mês"} />
        <Kpi label={saldoLabel} value={otVal(saldoMins)}
          sub={continuous ? "acúmulo contínuo" : home?.planLabel ? "plano " + home.planLabel : "sem plano"}
          tone={saldoTone} />
        <Kpi label="Tarefas pendentes" value={String(d.pendingCount)} sub="não estão em «feito»" to="/kanban" />
        <Kpi label="Bloqueios ativos" value={String(d.blockCount)} sub={d.blockedCardCount + " cartão(ões)"} tone={d.blockCount > 0 ? "warn" : undefined} to="/kanban" />
        <Kpi label={continuous ? "Previsão fim do mês" : "Previsão fechamento"} value={d.forecastLabel}
          sub={"ritmo " + d.pacePerDay + "/dia · " + d.remainingWorkdays + " dias úteis restantes"} tone={forecastTone} />
        <Kpi label="Hoje" value={hm(todayMins)} sub={dailyMins ? "jornada " + hm(dailyMins) : "sem jornada"} />
      </div>

      {d.err && <p className="err" role="alert">{d.err}</p>}

      <div className="dash-charts">
        <div className="card dash-card dash-wide">
          <p className="muted">{cumTitle} · {hm(saldoMins)} atual · {hm(d.forecastMins)} previsto p/ fim</p>
          {d.cumulative.length > 1 ? (
            <Bars height={180} yWidth={48} zero label={cumTitle}
              format={(v) => Math.round(v / 60) + "h"} snap={60} bars={cumulativeBars} />
          ) : (
            <p className="muted">Poucos dias de dados ainda.</p>
          )}
        </div>
        <div className="card dash-card">
          <p className="muted">Horas por semana · mês atual</p>
          {d.weekBars.length > 0 ? (
            <Bars height={180} yWidth={44} label="Horas por semana"
              format={(v) => v.toFixed(1) + "h"} snap={2} bars={weekBars} />
          ) : <p className="muted">Sem dados ainda.</p>}
        </div>
        <div className="card dash-card">
          <p className="muted">Tarefas por coluna</p>
          {d.columnBars.length > 0 ? (
            <Bars height={180} yWidth={28} label="Tarefas por coluna"
              format={String} snap={1} every={1} bars={columnBars} />
          ) : <p className="muted">Kanban sem colunas.</p>}
        </div>
        <div className="card dash-card">
          <p className="muted">Bloqueios por tipo</p>
          {d.blockBars.length > 0 ? (
            <Bars height={180} yWidth={28} label="Bloqueios por tipo"
              format={String} snap={1} bars={blockBars} />
          ) : <p className="muted">Nenhum bloqueio ativo. 🎉</p>}
        </div>
      </div>

      <div className="dash-lists">
        <div className="card dash-card">
          <div className="dash-list-head">
            <p className="muted">Tarefas pendentes</p>
            <Link className="btn dash-more" to="/kanban">Kanban →</Link>
          </div>
          {d.loading ? <p className="muted">Carregando…</p> : d.pending.length === 0 ? (
            <p className="muted">Sem pendências — tudo em dia.</p>
          ) : (
            <ul className="dash-list">
              {d.pending.map((p) => (
                <li key={p.id}>
                  <Link to="/kanban" className="dash-list-link">
                    <span className="dash-list-title">{p.title}</span>
                    <span className="muted dash-list-meta">{p.column || "—"}</span>
                  </Link>
                </li>
              ))}
              {d.pendingCount > d.pending.length && (
                <li className="muted dash-list-more">+{d.pendingCount - d.pending.length} outra(s)</li>
              )}
            </ul>
          )}
        </div>
        <div className="card dash-card">
          <div className="dash-list-head">
            <p className="muted">Bloqueios ativos</p>
            <Link className="btn dash-more" to="/kanban">Kanban →</Link>
          </div>
          {d.loading ? <p className="muted">Carregando…</p> : d.blocks.length === 0 ? (
            <p className="muted">Nenhum bloqueio. 🎉</p>
          ) : (
            <ul className="dash-list">
              {d.blocks.map((b) => (
                <li key={b.id}>
                  <Link to="/kanban" className="dash-list-link">
                    <span className="dash-list-title">{b.cardTitle}</span>
                    <span className="muted dash-list-meta">{b.kindLabel}{b.reason ? " · " + b.reason : ""}</span>
                  </Link>
                </li>
              ))}
            </ul>
          )}
        </div>
        <div className="card dash-card">
          <div className="dash-list-head">
            <p className="muted">Alertas</p>
            <Link className="btn dash-more" to="/config">Limiares →</Link>
          </div>
          {d.loading ? <p className="muted">Carregando…</p> : d.alerts.length === 0 ? (
            <p className="muted">Nenhum alerta por aqui.</p>
          ) : (
            <ul className="dash-list">
              {d.alerts.map((a) => (
                <li key={a.key}>
                  <Link to={a.route} className="dash-list-link alerts-row">
                    <span className={"alert-sev " + a.severity} aria-hidden="true" />
                    <span className="dash-act">
                      <span className="dash-list-title">{a.title}</span>
                      <span className="muted dash-list-meta">{a.detail}</span>
                    </span>
                    <span className={"alerts-tag " + a.severity}>{a.severity}</span>
                  </Link>
                </li>
              ))}
            </ul>
          )}
        </div>
        <div className="card dash-card">
          <div className="dash-list-head">
            <p className="muted">Atividades recentes</p>
          </div>
          {d.loading ? <p className="muted">Carregando…</p> : d.activities.length === 0 ? (
            <p className="muted">Sem atividade recente.</p>
          ) : (
            <ul className="dash-list">
              {d.activities.map((a, i) => (
                <li key={i}>
                  <Link to={a.to} className="dash-list-link">
                    <span className="dash-dot" style={{ background: KIND_META[a.kind].color }} />
                    <span className="dash-act">
                      <span className="dash-act-kind" style={{ color: KIND_META[a.kind].color }}>{KIND_META[a.kind].label}</span>
                      <span className="dash-list-title">{a.text}</span>
                    </span>
                    <span className="muted dash-list-meta">{relTime(a.date)}</span>
                  </Link>
                </li>
              ))}
            </ul>
          )}
        </div>
      </div>
    </section>
  );
}
