import { useCallback, useEffect, useState } from "react";
import { apiTableCount, apiTableData, apiTableDetails } from "../api";
import type { OrderSpec, TableDataResponse, TableDetails } from "../api";
import { theme, Badge, Btn, ErrorBanner, Loading } from "../ui";
import { DataViewer } from "../components/DataViewer";

export interface TableTabProps {
  connId: string;
  dbType?: string;
  readOnlyConnection?: boolean;
  schema: string;
  table: string;
  tableType: string;
  initialSubTab?: "data" | "columns" | "keys" | "ddl";
  initialWhere?: string;
  onOpenSql: (sql: string, title?: string) => void;
  onOpenRelatedTable: (schema: string, table: string, where: string) => void;
}

type SubTab = "data" | "columns" | "keys" | "ddl";

export function TableTab(props: TableTabProps) {
  const {
    connId, dbType, readOnlyConnection, schema, table, tableType,
    initialSubTab = "data", initialWhere = "", onOpenSql, onOpenRelatedTable,
  } = props;
  const isView = tableType.toUpperCase().includes("VIEW");

  const [subTab, setSubTab] = useState<SubTab>(initialSubTab);
  const [data, setData] = useState<TableDataResponse | null>(null);
  const [details, setDetails] = useState<TableDetails | null>(null);
  const [where, setWhere] = useState(initialWhere);
  const [orderBy, setOrderBy] = useState<OrderSpec[]>([]);
  const [limit, setLimit] = useState(100);
  const [offset, setOffset] = useState(0);
  const [totalCount, setTotalCount] = useState<number | null>(null);
  const [countingTotal, setCountingTotal] = useState(false);
  const [loadingData, setLoadingData] = useState(true);
  const [loadingDetails, setLoadingDetails] = useState(false);
  const [err, setErr] = useState<string | null>(null);
  const [ddlCopied, setDdlCopied] = useState(false);

  const loadData = useCallback(async (opts?: { where?: string; orderBy?: OrderSpec[]; limit?: number; offset?: number }) => {
    const w = opts?.where ?? where;
    const o = opts?.orderBy ?? orderBy;
    const lim = opts?.limit ?? limit;
    const off = opts?.offset ?? offset;
    setLoadingData(true);
    setErr(null);
    try {
      const res = await apiTableData({
        connectionId: connId,
        schema,
        table,
        limit: lim,
        offset: off,
        where: w || undefined,
        orderBy: o.length ? o : undefined,
      });
      setData(res);
    } catch (e: any) {
      setErr(e.message);
    }
    setLoadingData(false);
  }, [connId, schema, table, where, orderBy, limit, offset]);

  const loadDetails = useCallback(async () => {
    setLoadingDetails(true);
    try {
      const det = await apiTableDetails(connId, schema, table);
      setDetails(det);
    } catch {
      // non-fatal for views/limited permissions
    }
    setLoadingDetails(false);
  }, [connId, schema, table]);

  useEffect(() => {
    loadData({ where: initialWhere, orderBy: [], limit: 100, offset: 0 });
    loadDetails();
  }, [connId, schema, table]);

  const handleApplyWhere = (nextWhere: string) => {
    setWhere(nextWhere);
    setOffset(0);
    setTotalCount(null);
    loadData({ where: nextWhere, offset: 0 });
  };

  const handleOrderBy = (nextOrder: OrderSpec[]) => {
    setOrderBy(nextOrder);
    setOffset(0);
    loadData({ orderBy: nextOrder, offset: 0 });
  };

  const handlePageChange = (nextOffset: number, nextLimit: number) => {
    setOffset(nextOffset);
    setLimit(nextLimit);
    loadData({ offset: nextOffset, limit: nextLimit });
  };

  const handleCountTotal = async () => {
    setCountingTotal(true);
    try {
      const res = await apiTableCount(connId, schema, table, where || undefined);
      setTotalCount(res.count);
    } catch (e: any) {
      setErr(e.message);
    }
    setCountingTotal(false);
  };

  const readOnlyReason = isView
    ? "VIEW (somente leitura)"
    : readOnlyConnection
      ? "Conexão marcada como somente leitura"
      : undefined;

  return (
    <div style={{ display: "flex", flexDirection: "column", height: "100%", minHeight: 0, background: "#fff" }}>
      {/* Entity Header & Sub-tabs (CloudBeaver Properties / Data / DDL) */}
      <div style={{
        display: "flex", alignItems: "center", gap: 10, padding: "0 16px",
        borderBottom: `1px solid ${theme.border}`,
        background: "linear-gradient(180deg, #ffffff, #f8f9fd)",
      }}>
        <div style={{ fontWeight: 700, fontSize: 13, padding: "8px 0", display: "flex", alignItems: "center", gap: 6 }}>
          <span>{isView ? "👁" : "▤"}</span>
          <span>{schema}.{table}</span>
          <Badge color={isView ? "#7c3aed" : "#4f46e5"}>{isView ? "VIEW" : "TABLE"}</Badge>
        </div>

        <div style={{ display: "flex", gap: 2, marginLeft: 12 }}>
          {([
            { id: "data", label: "Dados" },
            { id: "columns", label: `Colunas${details ? ` (${details.columns.length})` : ""}` },
            { id: "keys", label: `Chaves & Índices${details ? ` (${details.primaryKeys.length + details.importedKeys.length + details.indexes.length})` : ""}` },
            { id: "ddl", label: "DDL" },
          ] as { id: SubTab; label: string }[]).map(t => (
            <button
              key={t.id}
              onClick={() => setSubTab(t.id)}
              style={{
                border: "none", background: subTab === t.id ? theme.accentSoft : "transparent",
                cursor: "pointer", padding: "6px 14px", borderRadius: 8,
                fontSize: 12, fontWeight: subTab === t.id ? 700 : 500,
                color: subTab === t.id ? theme.accent : theme.muted,
                marginBottom: 4, transition: "all .12s ease",
              }}
            >
              {t.label}
            </button>
          ))}
        </div>
      </div>

      {/* Sub-tab content */}
      {subTab === "data" && (
        <div style={{ flex: 1, minHeight: 0 }}>
          <DataViewer
            columns={data?.columns ?? details?.columns.map(c => c.name) ?? []}
            columnMeta={details?.columns ?? data?.columnMeta}
            rows={data?.rows ?? []}
            loading={loadingData}
            error={err}
            executedSql={data?.executedSql}
            editable={!isView}
            readOnlyReason={readOnlyReason}
            primaryKeys={details?.primaryKeys ?? data?.primaryKeys ?? []}
            dbType={dbType}
            connectionId={connId}
            schema={schema}
            table={table}
            importedKeys={details?.importedKeys ?? []}
            exportedKeys={details?.exportedKeys ?? []}
            whereClause={where}
            onApplyWhere={handleApplyWhere}
            orderBy={orderBy}
            onChangeOrderBy={handleOrderBy}
            limit={limit}
            offset={offset}
            hasMore={data?.hasMore ?? false}
            totalCount={totalCount}
            countingTotal={countingTotal}
            onPageChange={handlePageChange}
            onRequestTotalCount={handleCountTotal}
            onRefresh={() => loadData()}
            onNavigateReference={(refSchema, refTable, refWhere) => onOpenRelatedTable(refSchema, refTable, refWhere)}
          />
        </div>
      )}

      {subTab === "columns" && (
        <div style={{ flex: 1, overflow: "auto", padding: 14 }}>
          {loadingDetails && !details ? <Loading msg="Carregando colunas…" /> : !details ? (
            <ErrorBanner msg="Não foi possível carregar os metadados da tabela." />
          ) : (
            <table style={{ borderCollapse: "collapse", width: "100%", fontSize: 12 }}>
              <thead>
                <tr>
                  {["#", "Coluna", "Tipo", "Tamanho", "Nulo", "Chave", "Auto Inc", "Default", "Comentário"].map(h => (
                    <th key={h} style={metaTh}>{h}</th>
                  ))}
                </tr>
              </thead>
              <tbody>
                {details.columns.map(c => (
                  <tr key={c.name} style={{ borderBottom: `1px solid ${theme.border}` }}>
                    <td style={{ ...metaTd, color: theme.muted }}>{c.position}</td>
                    <td style={{ ...metaTd, fontWeight: 600 }}>{c.name}</td>
                    <td style={{ ...metaTd, fontFamily: "monospace" }}>{c.type}</td>
                    <td style={{ ...metaTd, fontFamily: "monospace", color: theme.muted }}>
                      {c.size ? (c.scale ? `${c.size},${c.scale}` : c.size) : "—"}
                    </td>
                    <td style={metaTd}>{c.nullable ? "NULL" : <b>NOT NULL</b>}</td>
                    <td style={metaTd}>
                      {c.primaryKey && <Badge color="#b45309">PK</Badge>}{" "}
                      {c.foreignKey && <Badge color="#7c3aed">FK</Badge>}
                    </td>
                    <td style={metaTd}>{c.autoIncrement ? "Sim" : "—"}</td>
                    <td style={{ ...metaTd, fontFamily: "monospace", color: theme.muted }}>{c.default ?? "—"}</td>
                    <td style={{ ...metaTd, color: theme.muted }}>{c.remarks || "—"}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          )}
        </div>
      )}

      {subTab === "keys" && (
        <div style={{ flex: 1, overflow: "auto", padding: 14, display: "flex", flexDirection: "column", gap: 18 }}>
          {loadingDetails && !details ? <Loading msg="Carregando chaves e índices…" /> : !details ? (
            <ErrorBanner msg="Metadados indisponíveis." />
          ) : (
            <>
              <section className="ds-fade-up">
                <h4 style={sectionTitle}>Chave Primária</h4>
                {details.primaryKeys.length === 0 ? (
                  <div style={{ color: theme.muted, fontSize: 12 }}>Nenhuma chave primária definida.</div>
                ) : (
                  <div style={{ display: "flex", gap: 6, flexWrap: "wrap" }}>
                    {details.primaryKeys.map(pk => <Badge key={pk} color="#b45309">🔑 {pk}</Badge>)}
                  </div>
                )}
              </section>

              <section>
                <h4 style={sectionTitle}>Chaves Estrangeiras — Saída ({details.importedKeys.length})</h4>
                {details.importedKeys.length === 0 ? (
                  <div style={{ color: theme.muted, fontSize: 12 }}>Nenhuma FK de saída.</div>
                ) : (
                  <table style={{ borderCollapse: "collapse", width: "100%", fontSize: 12 }}>
                    <thead><tr>{["Constraint", "Coluna", "Tabela Referenciada", "Coluna Referenciada"].map(h => <th key={h} style={metaTh}>{h}</th>)}</tr></thead>
                    <tbody>
                      {details.importedKeys.map((fk, i) => (
                        <tr key={i} style={{ borderBottom: `1px solid ${theme.border}` }}>
                          <td style={metaTd}>{fk.name}</td>
                          <td style={{ ...metaTd, fontFamily: "monospace" }}>{fk.fkColumn}</td>
                          <td style={{ ...metaTd, fontFamily: "monospace" }}>{fk.pkSchema || schema}.{fk.pkTable}</td>
                          <td style={{ ...metaTd, fontFamily: "monospace" }}>{fk.pkColumn}</td>
                        </tr>
                      ))}
                    </tbody>
                  </table>
                )}
              </section>

              <section>
                <h4 style={sectionTitle}>Referenciada Por — Entrada ({details.exportedKeys.length})</h4>
                {details.exportedKeys.length === 0 ? (
                  <div style={{ color: theme.muted, fontSize: 12 }}>Nenhuma tabela referencia esta.</div>
                ) : (
                  <table style={{ borderCollapse: "collapse", width: "100%", fontSize: 12 }}>
                    <thead><tr>{["Constraint", "Tabela Origem", "Coluna Origem", "Coluna Local"].map(h => <th key={h} style={metaTh}>{h}</th>)}</tr></thead>
                    <tbody>
                      {details.exportedKeys.map((fk, i) => (
                        <tr key={i} style={{ borderBottom: `1px solid ${theme.border}` }}>
                          <td style={metaTd}>{fk.name}</td>
                          <td style={{ ...metaTd, fontFamily: "monospace" }}>{fk.fkSchema || schema}.{fk.fkTable}</td>
                          <td style={{ ...metaTd, fontFamily: "monospace" }}>{fk.fkColumn}</td>
                          <td style={{ ...metaTd, fontFamily: "monospace" }}>{fk.pkColumn}</td>
                        </tr>
                      ))}
                    </tbody>
                  </table>
                )}
              </section>

              <section>
                <h4 style={sectionTitle}>Índices ({details.indexes.length})</h4>
                {details.indexes.length === 0 ? (
                  <div style={{ color: theme.muted, fontSize: 12 }}>Nenhum índice retornado pelo driver.</div>
                ) : (
                  <table style={{ borderCollapse: "collapse", width: "100%", fontSize: 12 }}>
                    <thead><tr>{["Índice", "Único", "Colunas"].map(h => <th key={h} style={metaTh}>{h}</th>)}</tr></thead>
                    <tbody>
                      {details.indexes.map((idx, i) => (
                        <tr key={i} style={{ borderBottom: `1px solid ${theme.border}` }}>
                          <td style={{ ...metaTd, fontWeight: 600 }}>{idx.name}</td>
                          <td style={metaTd}>{idx.unique ? <Badge color="#0f766e">UNIQUE</Badge> : "Não"}</td>
                          <td style={{ ...metaTd, fontFamily: "monospace" }}>{idx.columns.join(", ")}</td>
                        </tr>
                      ))}
                    </tbody>
                  </table>
                )}
              </section>
            </>
          )}
        </div>
      )}

      {subTab === "ddl" && (
        <div style={{ flex: 1, display: "flex", flexDirection: "column", padding: 14, gap: 10, minHeight: 0 }}>
          {loadingDetails && !details ? <Loading msg="Gerando DDL…" /> : (
            <>
              <div style={{ display: "flex", gap: 8 }}>
                <Btn variant="soft" onClick={() => {
                  navigator.clipboard?.writeText(details?.ddl ?? "");
                  setDdlCopied(true);
                  setTimeout(() => setDdlCopied(false), 1500);
                }}>
                  {ddlCopied ? "Copiado ✓" : "Copiar DDL"}
                </Btn>
                <Btn variant="ghost" onClick={() => onOpenSql(details?.ddl ?? "", `DDL ${table}`)}>
                  Abrir no Editor SQL
                </Btn>
              </div>
              <pre style={{
                flex: 1, margin: 0, padding: 14, overflow: "auto", borderRadius: 8,
                background: "linear-gradient(180deg, #101530, #0d1220)", color: theme.codeText,
                fontFamily: "ui-monospace, Menlo, Consolas, monospace", fontSize: 12.5, lineHeight: 1.6,
                border: `1px solid #1e2433`, boxShadow: "inset 0 1px 0 rgba(255,255,255,.04)",
              }}>
                {details?.ddl || "-- DDL indisponível."}
              </pre>
            </>
          )}
        </div>
      )}
    </div>
  );
}

const metaTh: React.CSSProperties = {
  textAlign: "left", padding: "7px 12px", background: "#f4f5fa",
  borderBottom: `1px solid ${theme.borderStrong}`, fontWeight: 700, color: theme.text,
  fontSize: 11.5, textTransform: "uppercase", letterSpacing: 0.3, whiteSpace: "nowrap",
};

const metaTd: React.CSSProperties = {
  padding: "6px 12px", color: theme.text, borderBottom: `1px solid ${theme.border}`,
};

const sectionTitle: React.CSSProperties = {
  margin: "0 0 8px", fontSize: 12, textTransform: "uppercase", color: theme.muted, letterSpacing: 0.4,
};
