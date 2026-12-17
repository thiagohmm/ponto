import { useEffect, useRef, useState } from "react";
import { useLocation } from "react-router-dom";
import { api } from "../api";
import { nowHm } from "../mask";
import { useCompany } from "../Company";
import type { Bank, DayInfo, Entry, Home } from "../types";

function mesPickerAtual() {
  const d = new Date();
  return d.getFullYear() + "-" + String(d.getMonth() + 1).padStart(2, "0");
}

function lastDiaIso(ym: string) {
  const [y, m] = ym.split("-").map(Number);
  const last = new Date(y, m, 0).getDate();
  return ym + "-" + String(last).padStart(2, "0");
}

function mesFromDia(dia: string) {
  const m = /^(\d{4}-\d{2})/.exec(dia);
  return m ? m[1] : "";
}

/** Deep link `?dia=YYYY-MM-DD&q=…` (global search Ctrl+K lands here). */
function urlParam(search: string, name: string): string {
  try {
    return new URLSearchParams(search).get(name) ?? "";
  } catch {
    return "";
  }
}

const DIA_ISO = /^\d{4}-\d{2}-\d{2}$/;

/** The filter that actually produced the rows on screen (drives banner/highlight). */
export type AppliedFilter = { q: string; dia: string; allDays: boolean };

export function useRegistrosData() {
  const { active } = useCompany();
  const loc = useLocation();
  const search = loc.search;
  const request = useRef(0);
  const lastBankYm = useRef<string | null>(null);
  const searchTimer = useRef<ReturnType<typeof setTimeout> | null>(null);
  const [loading, setLoading] = useState(true);
  const [home, setHome] = useState<Home | null>(null);
  const [rows, setRows] = useState<Entry[]>([]);
  const [total, setTotal] = useState(0);
  const [filterDur, setFilterDur] = useState("0:00");
  const [filterHours, setFilterHours] = useState("0.00");
  const [filterOpen, setFilterOpen] = useState(0);
  const [filterOt, setFilterOt] = useState(0);
  const [faltas, setFaltas] = useState<Set<string>>(new Set());
  const [normais, setNormais] = useState<Set<string>>(new Set());
  const [bank, setBank] = useState<Bank | null>(null);
  const [todayDay, setTodayDay] = useState<DayInfo | null>(null);
  const [clock, setClock] = useState(nowHm);
  const [q, setQ] = useState(() => urlParam(search, "q"));
  const [dia, setDia] = useState(() => {
    const v = urlParam(search, "dia");
    return DIA_ISO.test(v) ? v : "";
  });
  const [de, setDe] = useState(mesPickerAtual);
  const [ate, setAte] = useState(mesPickerAtual);
  // When false (default) a typed search ignores the month pickers and looks at
  // every day; changing a month picker flips it to true on purpose.
  const [restrictPeriod, setRestrictPeriod] = useState(false);
  const [applied, setApplied] = useState<AppliedFilter>({ q: "", dia: "", allDays: false });
  const [err, setErr] = useState("");

  async function load(
    nextQ = q,
    nextDia = dia,
    nextDe = de,
    nextAte = ate,
    mode: "all" | "filter" = "all",
    nextRestrict = restrictPeriod,
  ) {
    if (searchTimer.current) {
      clearTimeout(searchTimer.current);
      searchTimer.current = null;
    }
    const current = ++request.current;
    setLoading(true);
    setErr("");
    // Text search with no explicit day and no explicit period → all days.
    const allDays = Boolean(nextQ.trim()) && !nextDia && !nextRestrict;
    const useRange = !allDays && !nextDia && nextDe && nextAte;
    const deV = useRange && nextAte < nextDe ? nextAte : nextDe;
    const ateV = useRange && nextAte < nextDe ? nextDe : nextAte;
    const bankYm = useRange ? ateV : (mesFromDia(nextDia) || mesPickerAtual());
    const needBank = mode === "all" || lastBankYm.current !== bankYm;
    const hoje = (() => {
      const d = new Date();
      return [d.getFullYear(), String(d.getMonth() + 1).padStart(2, "0"), String(d.getDate()).padStart(2, "0")].join("-");
    })();
    try {
      const entriesPromise = allDays || !useRange
        ? api.entries({ q: nextQ, dia: nextDia, n: 500 })
        : api.entriesRange(deV + "-01", lastDiaIso(ateV), 500, nextQ);
      const bankPromise = needBank ? api.bank(bankYm || undefined) : Promise.resolve(null);
      const [h, list, bk, day] = await Promise.all([
        mode === "all" ? api.home() : Promise.resolve(null),
        entriesPromise,
        bankPromise,
        mode === "all" ? api.day(hoje) : Promise.resolve(null),
      ]);
      if (current !== request.current) return;
      if (h) setHome(h);
      setRows(list.entries);
      setTotal(list.total);
      setFilterDur(list.dur);
      setFilterHours(list.hours);
      setFilterOpen(list.open);
      setFilterOt(list.overtime);
      setFaltas(new Set(list.faltas));
      setNormais(new Set(list.normais));
      setApplied({ q: nextQ.trim(), dia: nextDia.trim(), allDays });
      if (bk) {
        lastBankYm.current = bankYm;
        setBank(bk);
      }
      if (day) setTodayDay(day);
      setClock(nowHm());
    } catch (e) {
      if (current === request.current) setErr(e instanceof Error ? e.message : "Não foi possível carregar os registros.");
    } finally {
      if (current === request.current) setLoading(false);
    }
  }

  useEffect(() => {
    lastBankYm.current = null;
    void load(q, dia, de, ate, "all");
  }, [active?.id]);

  // A deep link can arrive while the page is already mounted (the global search
  // navigates here without remounting): re-apply q/dia from the URL.
  const seenSearch = useRef(search);
  useEffect(() => {
    if (search === seenSearch.current) return;
    seenSearch.current = search;
    const nextQ = urlParam(search, "q");
    const v = urlParam(search, "dia");
    const nextDia = DIA_ISO.test(v) ? v : "";
    setQ(nextQ);
    setDia(nextDia);
    setRestrictPeriod(false);
    void load(nextQ, nextDia, de, ate, "filter");
    // de/ate are intentional closure values: the month pickers stay as they are.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [search]);

  useEffect(() => {
    const tick = window.setInterval(() => setClock(nowHm()), 30_000);
    const onFocus = () => setClock(nowHm());
    window.addEventListener("focus", onFocus);
    return () => {
      window.clearInterval(tick);
      window.removeEventListener("focus", onFocus);
    };
  }, []);

  /** Typing in the search box: debounce ~250 ms; Enter/Aplicar cancel and run now. */
  function typeQ(next: string) {
    setQ(next);
    if (searchTimer.current) clearTimeout(searchTimer.current);
    searchTimer.current = setTimeout(() => {
      searchTimer.current = null;
      void load(next);
    }, 250);
  }

  return {
    loading, home, rows, setRows, total, filterDur, filterHours, filterOpen, filterOt,
    faltas, setFaltas, normais, setNormais, bank, setBank, todayDay, setTodayDay,
    clock, setClock, q, setQ, typeQ, dia, setDia, de, setDe, ate, setAte, err, setErr, load,
    restrictPeriod, setRestrictPeriod, applied,
  };
}
