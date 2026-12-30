import { Fragment, useCallback, useEffect, useMemo, useRef, useState } from "react";
import { Link, useLocation } from "react-router-dom";
import { Bars } from "../ui/Bars";
import { api } from "../api";
import { JUST_CATEGORIES, loadJustCategories, matchesJustCategory, type JustCategoryCode } from "../justTaxonomy";
import { useConfirm } from "../ui/Confirm";
import { isEscuro, toggleTema } from "../theme";
import type { Bank, BankDay, Entry, PeriodSaldo } from "../types";
import { ApiError } from "../types";
import { highlightMatches } from "./noteSearch";
import { useRegistrosData } from "./useRegistrosData";
import { useQuickPunch } from "./useQuickPunch";

/** Plural of each fixed bank period, for the history chart title. */
const PERIOD_PLURAL: Record<string, string> = {
  monthly: "meses",
  bimonthly: "bimestres",
  quarterly: "trimestres",
  semiannual: "semestres",
  annual: "anos",
};

/** "banco de horas" for the continuous bank, "banco set–out/26" for a block. */
function bankSumLabel(bank: Bank): string {
  return bank.period === "continuous" ? "banco de horas" : "banco " + bank.blockLabel;
}

/** "YYYY-MM-DD" do relógio local — dia da batida rápida. */
function todayIso(): string {
  const d = new Date();
  return [
    d.getFullYear(),
    String(d.getMonth() + 1).padStart(2, "0"),
    String(d.getDate()).padStart(2, "0"),
  ].join("-");
}

function minsOf(e: Entry): number {
  if (!e.closed || !e.hours) return 0;
  const n = Number(e.hours);
  return Number.isFinite(n) ? Math.round(n * 60) : 0;
}

function hm(mins: number): string {
  const h = Math.floor(mins / 60);
  const m = mins % 60;
  return h + ":" + (m < 10 ? "0" : "") + m;
}

function dec(mins: number): string {
  return (mins / 60).toFixed(2);
}

function Ico({ path }: { path: string }) {
  return (
    <svg viewBox="0 0 24 24" aria-hidden="true">
      <path d={path} />
    </svg>
  );
}

const MOON = "M21 12.8A9 9 0 1 1 11.2 3a7 7 0 0 0 9.8 9.8z";
const SUN = "M12 17a5 5 0 1 0 0-10 5 5 0 0 0 0 10zM12 1v2M12 21v2M4.22 4.22l1.42 1.42M18.36 18.36l1.42 1.42M1 12h2M21 12h2M4.22 19.78l1.42-1.42M18.36 5.64l1.42 1.42";

/** Overtime value with sign: "+5:02" / "-1:05". */
function otVal(mins: number): string {
  const a = Math.abs(mins);
  const hm = Math.floor(a / 60) + ":" + String(a % 60).padStart(2, "0");
  return (mins > 0 ? "+" : mins < 0 ? "-" : "") + hm;
}

/** Overtime caption: "5.03 h extras" / "1.08 h banco de horas". */
function otCap(mins: number): string {
  return (Math.abs(mins) / 60).toFixed(2) + " h " + (mins < 0 ? "banco de horas" : "extras");
}

const CHART_Y_WIDTH = 40;

/** "2026-11" para o seletor de mês; o mês corrente é o padrão. */
function mesPickerAtual(): string {
  const d = new Date();
  return d.getFullYear() + "-" + String(d.getMonth() + 1).padStart(2, "0");
}

type DayGroup = {
  key: string;
  dia: string;
  d3: string;
  off: string;
  entries: Entry[];
  mins: number;
};

function groupByDay(rows: Entry[]): DayGroup[] {
  const groups: DayGroup[] = [];
  for (const e of rows) {
    const last = groups.at(-1);
    if (!last || last.key !== e.diaIso) {
      groups.push({ key: e.diaIso, dia: e.dia, d3: e.d3, off: e.off, entries: [e], mins: minsOf(e) });
    } else {
      last.entries.push(e);
      last.mins += minsOf(e);
    }
  }
  return groups;
}

/** Bar colour of one day of the bank chart: falta red, days off grey, workdays blue. */
function dayColor(d: BankDay): string {
  if (d.falta) return "#ff3b30";
  if (d.kind !== "work") return "#98989d";
  return "#007aff";
}

/** What the day is today, in one line: the kind plus the flags on it. */
function kindLabel(d: BankDay): string {
  const base = d.kind === "work" ? "dia útil"
             : d.kind === "weekend" ? "fim de semana"
             : d.kind === "holiday" ? "feriado"
             : d.kind === "optional" ? "opcional"
             : "seu dia off";
  return base + (d.falta ? " · falta" : "") + (d.normal ? " · normal" : "");
}

/** Justification cell with the searched terms highlighted (safe, no inner HTML). */
function JustCell({ text, query }: { text: string; query: string }) {
  if (!text) return null;
  if (!query.trim()) return <>{text}</>;
  return (
    <>
      {highlightMatches(text, query).map((s, i) =>
        s.match ? <mark key={i} className="search-hl">{s.text}</mark> : <Fragment key={i}>{s.text}</Fragment>,
      )}
    </>
  );
}

/** The `?entry=` deep-link id, when it is a positive integer. */
function entryIdOf(search: string): number | null {
  const v = new URLSearchParams(search).get("entry");
  const n = Number(v);
  return v && Number.isInteger(n) && n > 0 ? n : null;
}

export function RegistrosPage() {
  const confirm = useConfirm();
  const data = useRegistrosData();
  const {
    loading, home, rows, total, filterDur, filterHours, filterOpen, filterOt,
    faltas, normais, bank, todayDay,
    clock, setClock, q, setQ, typeQ, dia, setDia, de, setDe, ate, setAte, err, setErr, load,
    setRestrictPeriod, applied,
  } = data;
  const loc = useLocation();
  // Deep link from the global search (Ctrl+K): highlight and scroll to the row.
  const [focusId, setFocusId] = useState<number | null>(() => entryIdOf(loc.search));
  useEffect(() => {
    setFocusId(entryIdOf(loc.search));
  }, [loc.search]);
  const focusRow = useRef<HTMLTableRowElement | null>(null);
  const { punchMode, punch, busy: punchBusy, punchMsg, msg, setMsg } = useQuickPunch({
    home, todayDay, rows, setClock, setErr, reload: () => load(),
  });
  const [actionBusy, setBusy] = useState(false);
  const busy = punchBusy || actionBusy;
  const [sel, setSel] = useState("");
  const [justCat, setJustCat] = useState<JustCategoryCode | "">("");
  const [escuro, setEscuro] = useState(() => isEscuro());
  const [justCats, setJustCats] = useState(JUST_CATEGORIES);

  useEffect(() => {
    void loadJustCategories().then((cats) => setJustCats([...cats]));
  }, []);

  const visible = useMemo(() => {
    if (!justCat) return rows;
    return rows.filter((e) => matchesJustCategory(e.just, justCat));
  }, [rows, justCat]);
  const groups = useMemo(() => groupByDay(visible), [visible]);
  const pageMins = useMemo(() => visible.reduce((s, e) => s + minsOf(e), 0), [visible]);
  const selDay = bank?.days.find((d) => d.diaIso === sel) ?? null;

  // Scroll the deep-linked row into view once the rows it belongs to arrive.
  useEffect(() => {
    if (focusId == null) return;
    // jsdom (unit tests) does not implement scrollIntoView.
    focusRow.current?.scrollIntoView?.({ block: "center" });
  }, [focusId, groups]);

  const formatHours = useCallback((v: number) => Math.round(v / 60) + "h", []);

  const dayBars = useMemo(() => (bank?.days ?? []).map((d) => ({
    value: d.mins,
    label: String(Number(d.diaIso.slice(8, 10))),
    color: dayColor(d),
    tip: d.dia + " · " + hm(d.mins),
  })), [bank?.days]);

  const periodBars = useMemo(() => (bank?.periods ?? []).map((p) => ({
    value: p.saldoMins,
    label: p.label,
    color: p.saldoMins < 0 ? "#ff3b30" : "#34c759",
    tip: p.label + " · " + otVal(p.saldoMins),
  })), [bank?.periods]);

  /** Clique numa barra do gráfico diário: filtra a lista por esse dia. */
  function onChartDayClick(d: BankDay) {
    setDia(d.diaIso);
    setJustCat("");
    setSel("");
    void load(q, d.diaIso, de, ate, "filter");
  }

  /** Clique numa barra do gráfico do banco: filtra a lista por esse período. */
  function onChartPeriodClick(p: PeriodSaldo) {
    setDia("");
    setDe(p.fromYm);
    setAte(p.toYm);
    setSel("");
    setRestrictPeriod(true);
    void load(q, "", p.fromYm, p.toYm, "filter", true);
  }

  async function del(id: number) {
    if (!(await confirm({
      title: "Apagar #" + id,
      message: "O registro " + id + " sai do banco. Sem volta.",
      ok: "Apagar",
      tone: "stamp",
    }))) return;
    setBusy(true);
    try {
      await api.remove(id);
      await load();
    } catch (e) {
      setErr(e instanceof ApiError ? e.message : "não apagou");
    } finally {
      setBusy(false);
    }
  }

  async function toggleFlag(diaIso: string, dia: string, what: "falta" | "normal") {
    const on = !(what === "falta" ? faltas : normais).has(diaIso);
    if (!(await confirm(what === "falta"
      ? {
          title: "Falta",
          message: on
            ? "Marcar a falta de " + dia + " — desconta a jornada do banco de horas."
            : "Retirar a falta de " + dia + " — o dia volta à regra normal.",
          ok: on ? "Marcar falta" : "Retirar falta",
          tone: on ? "stamp" : "accent",
        }
      : {
          title: "Dia normal",
          message: on
            ? "Marcar " + dia + " como dia normal — as batidas pagam a jornada (não somam banco)."
            : "Desmarcar o dia normal de " + dia + " — as batidas voltam a somar ao banco.",
          ok: on ? "Marcar normal" : "Desmarcar",
          tone: on ? "ok" : "accent",
        }))) return;
    setBusy(true);
    setMsg("");
    try {
      const r = what === "falta" ? await api.setFalta(diaIso, on) : await api.setNormal(diaIso, on);
      setMsg(r.warn);
      await load();
    } catch (e) {
      setErr(e instanceof ApiError ? e.message : "não marcou");
    } finally {
      setBusy(false);
    }
  }

  const filtered = Boolean(q.trim() || justCat || dia.trim() || de !== ate);

  return (
    <>
      <section className="punch" aria-label="Batida rápida">
        <div className="punch-info">
          <b>{clock}</b>
          <span>
            {punchMode.kind === "in" && (todayDay?.lastOut
              ? "próxima entrada · última saída " + todayDay.lastOut
              : "sem aberto hoje")}
            {punchMode.kind === "out" && (
              <>aberto #{punchMode.open.id} desde {punchMode.open.tin}{punchMode.open.diaIso !== todayIso() ? " · " + punchMode.open.dia : ""}</>
            )}
            {punchMode.kind === "ambiguous" && punchMode.note}
          </span>
        </div>
        {punchMode.kind === "ambiguous" ? (
          <div className="punch-actions">
            {punchMode.opens[0] ? (
              <Link className="btn primary" to={"/edit/" + punchMode.opens[0].id}>
                editar #{punchMode.opens[0].id}
              </Link>
            ) : (
              <Link className="btn primary" to="/novo">Abrir formulário</Link>
            )}
            {punchMode.opens.length > 1 && (
              <span className="muted">+{punchMode.opens.length - 1} outro(s)</span>
            )}
          </div>
        ) : (
          <button
            type="button"
            className="btn primary"
            disabled={busy || loading}
            onClick={() => void punch()}
          >
            {busy ? "Batendo…" : punchMode.kind === "in" ? "Entrada agora" : "Saída agora"}
          </button>
        )}
      </section>
      {punchMsg && <p className="ok" role="status">{punchMsg}</p>}

      <div className="toolbar">
        <label>Buscar justificativa<input placeholder="Ex.: atestado" value={q}
          onChange={(e) => typeQ(e.target.value)}
          onKeyDown={(e) => { if (e.key === "Enter") void load(q, dia, de, ate, "filter"); }} /></label>
        <div className="just-cats" role="group" aria-label="Categorias de justificativa">
          {justCats.filter((c) => c.code !== "outro").map((c) => (
            <button
              key={c.code}
              type="button"
              className={"chip" + (justCat === c.code ? " sel" : "")}
              title={"filtrar por " + c.label + " (sinônimos locais)"}
              onClick={() => {
                const next = justCat === c.code ? "" : c.code;
                setJustCat(next);
                if (next && q.trim()) {
                  setQ("");
                  setRestrictPeriod(false);
                  void load("", dia, de, ate, "filter", false);
                }
              }}
            >{c.label}</button>
          ))}
        </div>
        <details className="advanced-filter"><summary>Mais filtros</summary><label>Data específica<input placeholder="Dia, mês ou ano" value={dia}
          onChange={(e) => setDia(e.target.value)}
          onKeyDown={(e) => { if (e.key === "Enter") void load(q, dia, de, ate, "filter"); }} /></label><small>Quando preenchida, esta data substitui o intervalo de meses.</small></details>
        <label>Do mês<input type="month" className="mes" title="do mês — a lista abre no mês corrente e aceita um período"
          value={de} max={ate || undefined} disabled={Boolean(dia)}
          onChange={(e) => {
            const v = e.target.value;
            if (!v) return;
            const a = ate && v > ate ? v : ate;
            setDe(v); setAte(a); setDia(""); setSel("");
            setRestrictPeriod(true);
            void load(q, "", v, a, "filter", true);
          }} /></label>
        <label>Até o mês<input type="month" className="mes" title="até mês — com o outro selecionado, vale o período inteiro"
          value={ate} min={de || undefined} disabled={Boolean(dia)}
          onChange={(e) => {
            const v = e.target.value;
            if (!v) return;
            const d2 = de && v < de ? v : de;
            setAte(v); setDe(d2); setDia(""); setSel("");
            setRestrictPeriod(true);
            void load(q, "", d2, v, "filter", true);
          }} /></label>
        <button className="btn tema" title="tema claro/escuro" aria-label="alternar tema"
          onClick={() => { toggleTema(); setEscuro(isEscuro()); }}>
          {escuro ? <Ico path={SUN} /> : <Ico path={MOON} />}
        </button>
        <button className="btn" disabled={loading} onClick={() => void load(q, dia, de, ate, "filter")}>Aplicar filtros</button>
        <button className="btn" onClick={() => { const m = mesPickerAtual(); setQ(""); setJustCat(""); setDia(""); setDe(m); setAte(m); setSel(""); setRestrictPeriod(false); setFocusId(null); void load("", "", m, m, "filter", false); }}>Limpar filtros</button>
        <Link className="btn primary push" to="/novo">+ Novo registro</Link>
        <Link className="btn" to="/exportar">PDF / XLS / CSV</Link>
      </div>

      {dia && <p className="warn">Data específica ativa: {dia}. O intervalo de meses está desativado.</p>}
      {applied.allDays && (
        <div className="search-scope-bar" role="status">
          <span>
            Buscando “{applied.q}” em todos os dias · {total} registro(s) em {groups.length} dia(s)
          </span>
          <button
            className="btn"
            disabled={loading}
            title="restringe a busca ao período Do mês/Até o mês"
            onClick={() => { setRestrictPeriod(true); void load(q, dia, de, ate, "filter", true); }}
          >
            Restringir ao período
          </button>
        </div>
      )}
      {Boolean(applied.q) && !applied.dia && !applied.allDays && (
        <div className="search-scope-bar" role="status">
          <span>
            Busca “{applied.q}” restrita ao período · {total} registro(s)
          </span>
          <button
            className="btn"
            disabled={loading}
            title="ignora o período e busca em todos os dias"
            onClick={() => { setRestrictPeriod(false); void load(q, "", de, ate, "filter", false); }}
          >
            Buscar em todos os dias
          </button>
        </div>
      )}
      {loading && <p role="status" className="muted">Carregando registros…</p>}
      <h2 className="section-title">Resultado do filtro</h2>
      <div className="filter-sum" title="total do filtro · horas extras do período · banco de horas">
        <div className="fs-item">
          <b>{filterDur}</b>
          <span>{filterHours} h no total</span>
        </div>
        <div className="fs-item">
          <b>{total}</b>
          <span>{filtered ? "registro(s) no filtro" : "registro(s)"}</span>
        </div>
        <div className={"fs-item" + (filterOt > 0 ? " pos" : filterOt < 0 ? " neg" : "")}>
          <b>{otVal(filterOt)}</b>
          <span>{otCap(filterOt)}</span>
        </div>
        {bank && (
          <div className={"fs-item" + (bank.saldoMins > 0 ? " pos" : bank.saldoMins < 0 ? " neg" : "")}>
            <b>{otVal(bank.saldoMins)}</b>
            <span title={bank.planLabel ? "plano para zerar o saldo do período" : ""}>
              {bankSumLabel(bank)}{bank.planLabel ? " · " + bank.planLabel : ""}
            </span>
          </div>
        )}
      </div>

      {filterOpen > 0 && (
        <p className="warn">{filterOpen} linha(s) incompleta(s) fora da soma</p>
      )}
      {msg && <p className="warn">{msg}</p>}
      {err && <p role="alert" className="err">{err}</p>}
      <div className="card">
        <p className="muted">
          {visible.length} na página{visible.length !== total ? " de " + total : ""}
          {" · "}{hm(pageMins)} ({dec(pageMins)} h)
          {justCat ? " · categoria " + (justCats.find((c) => c.code === justCat)?.label ?? justCat) : ""}
        </p>
        <div className="table-scroll"><table>
          <thead>
            <tr>
              <th>ID</th>
              <th>Entrada</th>
              <th>Saída</th>
              <th>Duração</th>
              <th>HORAS</th>
              <th>JUSTIFICATIVA</th>
              <th></th>
            </tr>
          </thead>
          <tbody>
            {groups.map((g) => (
              <Fragment key={g.key}>
                <tr className="day-head">
                  <td colSpan={7}>
                    <div className="day-head-row">
                      <span>
                        <b>{g.dia}</b>
                        <span className="muted"> {g.d3} · {g.entries.length} linha(s){g.off && " · " + g.off}</span>
                      </span>
                      <span className="row">
                        <span className="hours">{hm(g.mins)} ({dec(g.mins)} h)</span>
                        <button
                          className={"btn" + (faltas.has(g.key) ? " falta-on" : "")}
                          disabled={busy}
                          title="falta: desconta a jornada do banco de horas"
                          onClick={() => void toggleFlag(g.key, g.dia, "falta")}
                        >
                          {faltas.has(g.key) ? "falta ✓" : "falta"}
                        </button>
                        {g.off !== "" && (
                          <button
                            className={"btn" + (normais.has(g.key) ? " normal-on" : "")}
                            disabled={busy}
                            title="dia normal: as batidas pagam a jornada (não somam banco de horas)"
                            onClick={() => void toggleFlag(g.key, g.dia, "normal")}
                          >
                            {normais.has(g.key) ? "normal ✓" : "normal"}
                          </button>
                        )}
                      </span>
                    </div>
                  </td>
                </tr>
                {g.entries.map((e) => (
                  <tr key={e.id}
                    id={"registro-" + e.id}
                    ref={e.id === focusId ? focusRow : undefined}
                    className={(e.open ? "open" : e.note ? "note" : "") + (e.id === focusId ? " entry-focus" : "")}>
                    <td>{e.id}</td>
                    <td>{e.tin || "—"}</td>
                    <td>{e.tout || "—"}</td>
                    <td>{e.dur}</td>
                    <td>{e.hours || "—"}</td>
                    <td><JustCell text={e.just} query={applied.q} /></td>
                    <td>
                      <details className="record-actions"><summary>Ações</summary><div className="actions">
                        <Link className="btn" to={"/edit/" + e.id}>editar</Link>
                        <button className="btn danger" disabled={busy} onClick={() => void del(e.id)}>apagar</button>
                      </div></details>
                    </td>
                  </tr>
                ))}
              </Fragment>
            ))}
            {visible.length === 0 && (
              <tr><td colSpan={7} className="muted">Nenhum registro encontrado. Ajuste os filtros ou crie um novo registro.</td></tr>
            )}
          </tbody>
        </table></div>
      </div>

      {bank && (
        <>
          <p className="muted chart-hint">Clique numa barra para filtrar a lista por esse dia ou período.</p>
          <div className="charts">
          <div className="card">
            <p className="muted">
              minutos por dia · {hm(bank.dailyMins)} por dia
              {bank.planLabel && <> · plano <b>{bank.planLabel}</b> (linha a {hm(bank.dailyMins + bank.planMins)})</>}
            </p>
            <Bars height={220} yWidth={CHART_Y_WIDTH} every={2} label="minutos por dia"
              format={formatHours}
              snap={60}
              mark={bank.dailyMins + bank.planMins}
              onPick={(i) => {
                const d = bank.days[i];
                if (d) onChartDayClick(d);
              }}
              bars={dayBars} />
            {bank.days.length > 0 && (
              <div className="day-chips" title="clique num dia para marcar falta ou dia normal (vale para dia vazio e futuro)">
                {bank.days.map((d) => (
                  <button key={d.diaIso}
                    className={"chip" + (d.falta ? " c-falta" : d.normal ? " c-normal" : d.kind === "work" ? " c-work" : " c-off")
                             + (sel === d.diaIso ? " sel" : "")}
                    title={d.dia + " · " + kindLabel(d)}
                    onClick={() => setSel(sel === d.diaIso ? "" : d.diaIso)}>
                    {d.diaIso.slice(8, 10)}
                  </button>
                ))}
              </div>
            )}
            {selDay && (
              <div className="chip-actions">
                <b>{selDay.dia}</b>
                <span className="muted">{kindLabel(selDay)}</span>
                <button className={"btn" + (faltas.has(selDay.diaIso) ? " falta-on" : "")} disabled={busy}
                  title="falta: desconta a jornada do banco de horas"
                  onClick={() => void toggleFlag(selDay.diaIso, selDay.dia, "falta")}>
                  {faltas.has(selDay.diaIso) ? "falta ✓" : "falta"}
                </button>
                <button className={"btn" + (normais.has(selDay.diaIso) ? " normal-on" : "")} disabled={busy}
                  title="dia normal: as batidas pagam a jornada (não somam banco de horas)"
                  onClick={() => void toggleFlag(selDay.diaIso, selDay.dia, "normal")}>
                  {normais.has(selDay.diaIso) ? "normal ✓" : "normal"}
                </button>
              </div>
            )}
          </div>
          <div className="card">
            <p className="muted">
              banco de horas · {bank.period === "continuous"
                ? "saldo acumulado desde o primeiro registro"
                : "últimos 12 " + (PERIOD_PLURAL[bank.period] ?? "períodos")}
            </p>
            <Bars height={220} yWidth={CHART_Y_WIDTH}
              label={"banco de horas, " + (bank.period === "continuous"
                ? "saldo acumulado"
                : "últimos 12 " + (PERIOD_PLURAL[bank.period] ?? "períodos"))}
              zero
              format={formatHours}
              snap={60}
              onPick={(i) => {
                const p = bank.periods[i];
                if (p) onChartPeriodClick(p);
              }}
              bars={periodBars} />
          </div>
          </div>
        </>
      )}
    </>
  );
}