import { useEffect, useMemo, useRef, useState } from "react";
import { api } from "../api";
import { useCompany } from "../Company";
import type { Alert, Bank, Entry, Home, KanbanBoard, Note } from "../types";

/** Coluna "feito" (comparação normalizada) — mesma regra do Kanban. */
function normalizeColumnName(name: string) {
  return name.trim().toLocaleLowerCase("pt-BR").replace(/\s+/g, " ");
}

function isDoneColumn(name: string) {
  return normalizeColumnName(name) === "feito";
}

/** Datas ISO ou BR ("dd/mm/yyyy") viram Date legível. */
function parseWhen(s: string): Date | null {
  if (!s) return null;
  const iso = s.includes("-") ? s.replace(" ", "T") : null;
  const d = iso ? new Date(iso) : null;
  if (d && !Number.isNaN(d.getTime())) return d;
  const m = /^(\d{2})\/(\d{2})\/(\d{4})(?:[ T](\d{2}):(\d{2})(?::(\d{2}))?)?$/.exec(s.trim());
  if (m) {
    const br = new Date(Number(m[3]), Number(m[2]) - 1, Number(m[1]), Number(m[4] ?? 0), Number(m[5] ?? 0), Number(m[6] ?? 0));
    if (!Number.isNaN(br.getTime())) return br;
  }
  return null;
}

export type DashboardActivity = {
  at: string;
  date: Date;
  kind: "ponto" | "tarefa" | "bloqueio" | "nota";
  text: string;
  to: string;
};

export type DashboardBlock = {
  id: number;
  cardId: number;
  cardTitle: string;
  kind: string;
  kindLabel: string;
  reason: string;
  crea: string;
};

export type DashboardData = {
  loading: boolean;
  err: string;
  reload: () => void;
  pendingCount: number;
  pending: { id: number; title: string; column: string }[];
  blockedCardCount: number;
  blockCount: number;
  blocks: DashboardBlock[];
  alerts: Alert[];
  activities: DashboardActivity[];
  forecastMins: number;
  forecastLabel: string;
  pacePerDay: string;
  remainingWorkdays: number;
  weekBars: { label: string; hours: number }[];
  columnBars: { label: string; count: number }[];
  blockBars: { label: string; count: number }[];
  cumulative: { label: string; saldo: number }[];
};

/** Tolerância padrão de atraso (min) quando a empresa não define uma — mesma do backend (BankRules). */
const TOLERANCE_MINS = 5;

/** Contributo diário de um dia ao saldo, replicando BankRules.day. */
function daySaldo(d: { mins: number; falta: boolean; normal: boolean; kind: string }, daily: number, tolerance: number): number {
  if (d.falta) return d.mins - daily;
  const off = d.kind !== "work" && d.kind !== "falta";
  if (!d.normal && off) return d.mins;
  if (d.mins <= 0 && !d.falta) return 0;
  const raw = d.mins - daily;
  return Math.abs(raw) <= tolerance ? 0 : raw;
}

export function useDashboard(home: Home | null, bank: Bank | null): DashboardData {
  const { active } = useCompany();
  const request = useRef(0);
  const [loading, setLoading] = useState(true);
  const [err, setErr] = useState("");
  const [board, setBoard] = useState<KanbanBoard | null>(null);
  const [notes, setNotes] = useState<Note[]>([]);
  const [entries, setEntries] = useState<Entry[]>([]);
  const [alerts, setAlerts] = useState<Alert[]>([]);

  async function reload() {
    const current = ++request.current;
    setLoading(true);
    setErr("");
    try {
      const [bk, nl, el, al] = await Promise.all([
        api.kanban(),
        api.notes().catch(() => null),
        api.entries({ n: 8 }).catch(() => null),
        api.alerts().catch(() => null),
      ]);
      if (current !== request.current) return;
      setBoard(bk);
      setNotes(nl?.notes ?? []);
      setEntries(el?.entries ?? []);
      setAlerts(al?.alerts ?? []);
    } catch (e) {
      if (current === request.current) setErr(e instanceof Error ? e.message : "não carregou o painel");
    } finally {
      if (current === request.current) setLoading(false);
    }
  }

  const lastCompanyId = useRef(0);

  useEffect(() => {
    lastCompanyId.current = active?.id ?? 0;
    void reload();
  }, [active?.id]);

  const columnName = useMemo(() => {
    const map = new Map<number, string>();
    for (const c of board?.columns ?? []) map.set(c.id, c.name);
    return map;
  }, [board]);

  const data = useMemo<DashboardData>(() => {
    const columns = board?.columns ?? [];
    const cards = board?.cards ?? [];
    const doneIds = new Set(columns.filter((c) => isDoneColumn(c.name)).map((c) => c.id));

    const pending = cards
      .filter((c) => !doneIds.has(c.columnId))
      .map((c) => ({ id: c.id, title: c.title, column: columnName.get(c.columnId) ?? "" }));

    const blocks: DashboardBlock[] = [];
    for (const c of cards) {
      for (const b of c.blocks ?? []) {
        if (!b.cleared) {
          blocks.push({
            id: b.id,
            cardId: c.id,
            cardTitle: c.title,
            kind: b.kind,
            kindLabel: b.kindLabel,
            reason: b.reason,
            crea: b.crea,
          });
        }
      }
    }
    blocks.sort((a, b) => (parseWhen(b.crea)?.getTime() ?? 0) - (parseWhen(a.crea)?.getTime() ?? 0));

    const blockedCardIds = new Set(blocks.map((b) => b.cardId));

    // Atividades recentes: entradas, cartões, bloqueios e notas, por data.
    const acts: DashboardActivity[] = [];
    for (const e of entries) {
      const d = parseWhen(e.crea);
      if (d) acts.push({ at: e.crea, date: d, kind: "ponto", text: `Batida #${e.id} · ${e.dia}`, to: "/edit/" + e.id });
    }
    for (const c of [...cards].sort((a, b) => (parseWhen(b.upd)?.getTime() ?? 0) - (parseWhen(a.upd)?.getTime() ?? 0)).slice(0, 5)) {
      const d = parseWhen(c.upd);
      if (d) acts.push({ at: c.upd, date: d, kind: "tarefa", text: `Cartão «${c.title}» atualizado`, to: "/kanban" });
    }
    for (const b of blocks.slice(0, 4)) {
      const d = parseWhen(b.crea);
      if (d) acts.push({ at: b.crea, date: d, kind: "bloqueio", text: `Bloqueio: ${b.cardTitle}`, to: "/kanban" });
    }
    for (const n of [...notes].sort((a, b) => (parseWhen(b.upd)?.getTime() ?? 0) - (parseWhen(a.upd)?.getTime() ?? 0)).slice(0, 4)) {
      const d = parseWhen(n.upd);
      if (d) acts.push({ at: n.upd, date: d, kind: "nota", text: `Nota «${n.title}» atualizada`, to: "/notas/" + n.id });
    }
    acts.sort((a, b) => b.date.getTime() - a.date.getTime());
    const activities = acts.slice(0, 8);

    // Previsão de fechamento: saldo atual + ritmo médio dos dias já trabalhados.
    const daily = bank?.dailyMins ?? 0;
    const tol = bank?.toleranceMins ?? TOLERANCE_MINS;
    let saldoAtual = home?.saldoMins ?? bank?.saldoMins ?? 0;
    let cumulative: { label: string; saldo: number }[] = [];
    let weeksMap = new Map<number, number>();
    const todayIso = (() => {
      const d = new Date();
      return d.getFullYear() + "-" + String(d.getMonth() + 1).padStart(2, "0") + "-" + String(d.getDate()).padStart(2, "0");
    })();
    if (bank) {
      saldoAtual = bank.saldoMins;
      // Carry-over at the start of the month: the balance may include days
      // before the 1st (continuous bank, or a fixed block that started in an
      // earlier month), so the curve starts from that carry-over and ends at
      // the current balance.
      let past = 0;
      for (const d of bank.days) {
        if (d.diaIso > todayIso) break;
        past += daySaldo(d, daily, tol);
      }
      let cum = saldoAtual - past;
      const byWeek = new Map<number, number>();
      for (const d of bank.days) {
        if (d.diaIso > todayIso) break;
        cum += daySaldo(d, daily, tol);
        cumulative.push({ label: d.diaIso.slice(8, 10), saldo: cum });
        const firstDay = bank.days[0];
        const week = firstDay ? Math.floor((Number(d.diaIso.slice(8, 10)) - 1) / 7) + 1 : 1;
        byWeek.set(week, (byWeek.get(week) ?? 0) + d.mins);
      }
      weeksMap = byWeek;
    }
    // The continuous bank has no block end (remaining = 0): project to the end
    // of the current month using the days the calendar still holds.
    const remainingWorkdays = bank && bank.period === "continuous"
      ? bank.days.filter((d) => d.diaIso > todayIso && d.kind === "work").length
      : bank?.remaining ?? 0;
    const workDaysWorked = (bank?.days ?? []).filter((d) => d.kind === "work" && d.diaIso <= todayIso && d.mins > 0).length;
    const pace = workDaysWorked > 0 ? saldoAtual / workDaysWorked : 0;
    const forecastMins = Math.round(saldoAtual + pace * remainingWorkdays);

    const weekBars = [...weeksMap.entries()].sort((a, b) => a[0] - b[0]).map(([w, mins]) => ({
      label: "S" + w,
      hours: Math.round((mins / 60) * 10) / 10,
    }));

    const colCounts = new Map<string, number>();
    for (const c of columns) colCounts.set(c.name, 0);
    for (const c of cards) colCounts.set(columnName.get(c.columnId) ?? "?", (colCounts.get(columnName.get(c.columnId) ?? "?") ?? 0) + 1);
    const columnBars = columns.map((c) => ({ label: c.name, count: colCounts.get(c.name) ?? 0 }));

    const blockKindCounts = new Map<string, number>();
    for (const b of blocks) blockKindCounts.set(b.kindLabel, (blockKindCounts.get(b.kindLabel) ?? 0) + 1);
    const blockBars = [...blockKindCounts.entries()].map(([label, count]) => ({ label, count }));

    const fmtMins = (m: number) => {
      const h = Math.floor(Math.abs(m) / 60);
      const mm = Math.abs(m) % 60;
      return h + ":" + String(mm).padStart(2, "0");
    };

    return {
      loading,
      err,
      reload,
      pendingCount: pending.length,
      pending: pending.slice(0, 6),
      blockedCardCount: blockedCardIds.size,
      blockCount: blocks.length,
      blocks: blocks.slice(0, 6),
      alerts: alerts.slice(0, 5),
      activities,
      forecastMins,
      forecastLabel: (forecastMins >= 0 ? "+" : "-") + fmtMins(forecastMins),
      pacePerDay: (pace >= 0 ? "+" : "-") + fmtMins(Math.round(Math.abs(pace))),
      remainingWorkdays,
      weekBars,
      columnBars,
      blockBars,
      cumulative,
    };
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [home, bank, board, notes, entries, alerts, loading, err]);

  return data;
}
