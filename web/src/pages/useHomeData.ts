import { useEffect, useRef, useState } from "react";
import { api } from "../api";
import { useCompany } from "../Company";
import type { Bank, Home } from "../types";

/**
 * Dados mínimos da home (dashboard): o resumo do mês e o banco de horas do mês
 * corrente. A lógica completa de registros/filtros mora em useRegistrosData.
 */
export function useHomeData() {
  const { active } = useCompany();
  const request = useRef(0);
  const [loading, setLoading] = useState(true);
  const [home, setHome] = useState<Home | null>(null);
  const [bank, setBank] = useState<Bank | null>(null);
  const [err, setErr] = useState("");

  async function reload() {
    const current = ++request.current;
    setLoading(true);
    setErr("");
    try {
      const [h, bk] = await Promise.all([api.home(), api.bank()]);
      if (current !== request.current) return;
      setHome(h);
      setBank(bk);
    } catch (e) {
      if (current === request.current) setErr(e instanceof Error ? e.message : "Não foi possível carregar o painel.");
    } finally {
      if (current === request.current) setLoading(false);
    }
  }

  useEffect(() => {
    void reload();
  }, [active?.id]);

  return { loading, home, bank, err, reload };
}