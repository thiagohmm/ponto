import { Dashboard } from "./Dashboard";
import { useHomeData } from "./useHomeData";

/** Home = dashboard: KPIs, gráficos e listas da jornada. Os registros vivem em /registros. */
export function HomePage() {
  const { home, bank, err } = useHomeData();
  return (
    <>
      {err && <p role="alert" className="err">{err}</p>}
      <Dashboard home={home} bank={bank} />
    </>
  );
}