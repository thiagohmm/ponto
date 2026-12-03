import { useMemo, useState } from "react";
import { apiTestDraftConnection } from "../api";
import type { Connection, ConnectionDraft, TestConnectionResult } from "../api";
import { theme, Btn, Field, inputStyle, ErrorBanner, Badge } from "../ui";

const DB_TYPES = [
  { id: "POSTGRESQL", label: "PostgreSQL", port: 5432, dbPlaceholder: "postgres" },
  { id: "MYSQL", label: "MySQL", port: 3306, dbPlaceholder: "app" },
  { id: "ORACLE", label: "Oracle", port: 1521, dbPlaceholder: "ORCLPDB1" },
  { id: "SQLSERVER", label: "SQL Server", port: 1433, dbPlaceholder: "master" },
] as const;

const DEFAULT_PORTS: Record<string, number> = {
  POSTGRESQL: 5432, MYSQL: 3306, ORACLE: 1521, SQLSERVER: 1433,
};

const AUTH_MODELS: Record<string, { id: string; label: string; needsUser: boolean; needsPass: boolean }[]> = {
  POSTGRESQL: [
    { id: "NATIVE", label: "Usuário e senha (Native)", needsUser: true, needsPass: true },
    { id: "PGPASS", label: "Arquivo .pgpass (PgPass)", needsUser: true, needsPass: false },
    { id: "KERBEROS", label: "Kerberos / GSSAPI", needsUser: false, needsPass: false },
    { id: "TRUST", label: "Trust (sem senha)", needsUser: true, needsPass: false },
  ],
  MYSQL: [
    { id: "NATIVE", label: "Usuário e senha (Native)", needsUser: true, needsPass: true },
    { id: "NO_AUTH", label: "Sem senha (No Auth)", needsUser: false, needsPass: false },
  ],
  ORACLE: [
    { id: "NATIVE", label: "Usuário e senha (Oracle Native)", needsUser: true, needsPass: true },
    { id: "OS", label: "OS Authentication (sem senha)", needsUser: false, needsPass: false },
    { id: "KERBEROS", label: "Kerberos (KERBEROS5)", needsUser: false, needsPass: false },
    { id: "WALLET", label: "Oracle Wallet (mTLS / Autonomous)", needsUser: false, needsPass: false },
  ],
  SQLSERVER: [
    { id: "SQL_SERVER", label: "SQL Server Authentication", needsUser: true, needsPass: true },
    { id: "WINDOWS_NTLM", label: "Windows NTLM (cross-platform)", needsUser: true, needsPass: true },
    { id: "WINDOWS_INTEGRATED", label: "Windows Integrated (SSO local)", needsUser: false, needsPass: false },
    { id: "KERBEROS", label: "Kerberos (JavaKerberos)", needsUser: false, needsPass: false },
    { id: "AZURE_AD_PASSWORD", label: "Microsoft Entra ID (Password)", needsUser: true, needsPass: true },
    { id: "AZURE_AD_INTEGRATED", label: "Microsoft Entra ID (Integrated)", needsUser: false, needsPass: false },
    { id: "AZURE_AD_SERVICE_PRINCIPAL", label: "Microsoft Entra ID (Service Principal)", needsUser: true, needsPass: true },
    { id: "AZURE_AD_MSI", label: "Microsoft Entra ID (Managed Identity)", needsUser: false, needsPass: false },
  ],
};

const ORACLE_ROLES = ["NORMAL", "SYSDBA", "SYSOPER", "SYSBACKUP", "SYSDG", "SYSKM", "SYSRAC"] as const;

const DRIVER_PRESETS: Record<string, { key: string; value: string; hint: string }[]> = {
  POSTGRESQL: [
    { key: "socketTimeout", value: "30", hint: "Timeout de leitura (s)" },
    { key: "reWriteBatchedInserts", value: "true", hint: "Otimiza inserts em lote" },
    { key: "prepareThreshold", value: "5", hint: "Prepared statements no servidor" },
    { key: "tcpKeepAlive", value: "true", hint: "Keep-alive TCP" },
  ],
  MYSQL: [
    { key: "socketTimeout", value: "30000", hint: "Timeout de leitura (ms)" },
    { key: "useCompression", value: "true", hint: "Compressão de protocolo" },
    { key: "tinyInt1isBit", value: "false", hint: "TINYINT(1) como número" },
    { key: "allowMultiQueries", value: "true", hint: "Múltiplas queries por statement" },
  ],
  ORACLE: [
    { key: "defaultRowPrefetch", value: "100", hint: "Linhas por fetch" },
    { key: "oracle.jdbc.ReadTimeout", value: "60000", hint: "Read timeout (ms)" },
    { key: "oracle.jdbc.timezoneAsRegion", value: "false", hint: "Evita erro ORA-01882" },
    { key: "v$session.program", value: "Ponto SQL", hint: "Nome em v$session" },
  ],
  SQLSERVER: [
    { key: "sendStringParametersAsUnicode", value: "false", hint: "Evita scan em VARCHAR" },
    { key: "socketTimeout", value: "60000", hint: "Read timeout (ms)" },
    { key: "workstationID", value: "PontoSQL", hint: "Workstation ID" },
    { key: "packetSize", value: "8000", hint: "Tamanho do pacote TDS" },
  ],
};

type Tab = "main" | "ssl" | "ssh" | "props";

export function emptyDraft(type = "POSTGRESQL"): ConnectionDraft {
  return {
    name: "",
    type,
    connectionMode: "HOST",
    jdbcUrl: "",
    host: "127.0.0.1",
    port: DEFAULT_PORTS[type] ?? 5432,
    database: "",
    user: "",
    password: "",
    authModel: type === "SQLSERVER" ? "SQL_SERVER" : "NATIVE",
    environment: "",
    readOnly: false,
    autoCommit: true,
    connectTimeout: 15,
    queryTimeout: 0,
    oracleConnectBy: "SERVICE",
    oracleRole: "NORMAL",
    tnsAdmin: "",
    oracleSslServerDnMatch: true,
    oracleSslServerCertDn: "",
    currentSchema: "",
    applicationName: "Ponto SQL",
    sslFactory: "",
    allowPublicKeyRetrieval: false,
    serverTimezone: "",
    zeroDateTimeBehavior: "",
    enabledTlsProtocols: "",
    instanceName: "",
    domain: "",
    serverSpn: "",
    encrypt: "",
    hostNameInCertificate: "",
    multiSubnetFailover: false,
    applicationIntent: "",
    ssl: false,
    sslMode: type === "MYSQL" ? "REQUIRED" : "verify-full",
    sslProtocol: "TCP",
    sslCaCert: "",
    sslClientCert: "",
    sslClientKey: "",
    sslKeyPassword: "",
    sslTrustPassword: "",
    sslTrustServer: false,
    sslWallet: "",
    sslTrustStore: "",
    sslKeyStore: "",
    sshEnabled: false,
    sshHost: "",
    sshPort: 22,
    sshUser: "",
    sshAuthType: "PASSWORD",
    sshPassword: "",
    sshPrivateKeyPath: "",
    sshPrivateKey: "",
    sshPassphrase: "",
    sshLocalPort: 0,
    sshAliveIntervalMs: 30000,
    sshConnectTimeoutMs: 15000,
    driverProperties: {},
  };
}

export function connectionToDraft(c: Connection, duplicate = false): ConnectionDraft {
  return {
    ...emptyDraft(c.type),
    ...c,
    id: duplicate ? undefined : c.id,
    name: duplicate ? `${c.name} (cópia)` : c.name,
    password: "",
    sslKeyPassword: "",
    sslTrustPassword: "",
    sshPassword: "",
    sshPrivateKey: "",
    sshPassphrase: "",
    driverProperties: { ...(c.driverProperties ?? {}) },
  };
}

function previewJdbcUrl(f: ConnectionDraft): string {
  const type = (f.type ?? "POSTGRESQL").toUpperCase();
  const mode = (f.connectionMode ?? "HOST").toUpperCase();
  const oracleBy = (f.oracleConnectBy ?? "SERVICE").toUpperCase();
  if (mode === "URL" || (type === "ORACLE" && oracleBy === "CUSTOM")) {
    return f.jdbcUrl?.trim() || "jdbc:...";
  }
  const host = f.sshEnabled ? "127.0.0.1" : (f.host?.trim() || "<host>");
  const port = f.sshEnabled ? (f.sshLocalPort || "<ssh-port>") : (f.port || DEFAULT_PORTS[type]);
  const db = f.database?.trim() || "";
  if (type === "POSTGRESQL") {
    const q: string[] = [];
    if (f.ssl) q.push(`sslmode=${f.sslMode || "require"}`);
    if (f.currentSchema?.trim()) q.push(`currentSchema=${f.currentSchema.trim()}`);
    if (f.applicationName?.trim()) q.push(`ApplicationName=${f.applicationName.trim()}`);
    return `jdbc:postgresql://${host}:${port}/${db}${q.length ? "?" + q.join("&") : ""}`;
  }
  if (type === "MYSQL") {
    const q = ["useUnicode=true", "characterEncoding=UTF-8", f.ssl ? `sslMode=${f.sslMode || "REQUIRED"}` : "useSSL=false"];
    if (f.allowPublicKeyRetrieval) q.push("allowPublicKeyRetrieval=true");
    if (f.serverTimezone?.trim()) q.push(`serverTimezone=${f.serverTimezone.trim()}`);
    return `jdbc:mysql://${host}:${port}${db ? "/" + db : ""}?${q.join("&")}`;
  }
  if (type === "SQLSERVER") {
    const inst = f.instanceName?.trim();
    let u = `jdbc:sqlserver://${host}${inst && !port ? "\\" + inst : port ? ":" + port : ""}`;
    if (inst && port) u += `;instanceName=${inst}`;
    if (db) u += `;databaseName=${db}`;
    const enc = f.encrypt || (f.ssl ? "true" : "");
    if (enc) u += `;encrypt=${enc}`;
    if (f.ssl || enc === "true" || enc === "strict") u += `;trustServerCertificate=${Boolean(f.sslTrustServer)}`;
    if (f.multiSubnetFailover) u += `;multiSubnetFailover=true`;
    if (f.applicationIntent) u += `;applicationIntent=${f.applicationIntent}`;
    return u;
  }
  if (type === "ORACLE") {
    if (oracleBy === "TNS") return `jdbc:oracle:thin:@${db || "<tns_alias>"}`;
    const tcps = Boolean(f.ssl || f.sslProtocol === "TCPS");
    if (oracleBy === "SID") {
      return tcps
        ? `jdbc:oracle:thin:@(DESCRIPTION=(ADDRESS=(PROTOCOL=TCPS)(HOST=${host})(PORT=${port}))(CONNECT_DATA=(SID=${db || "<sid>"})))`
        : `jdbc:oracle:thin:@${host}:${port}:${db || "<sid>"}`;
    }
    return tcps
      ? `jdbc:oracle:thin:@(DESCRIPTION=(ADDRESS=(PROTOCOL=TCPS)(HOST=${host})(PORT=${port}))(CONNECT_DATA=(SERVICE_NAME=${db || "<service>"})))`
      : `jdbc:oracle:thin:@//${host}:${port}/${db || "<service>"}`;
  }
  return "";
}

export interface ConnectionFormProps {
  initial: ConnectionDraft;
  editingId: string | null;
  onSave: (draft: ConnectionDraft, openAfter: boolean) => Promise<void>;
  onCancel: () => void;
}

export function ConnectionForm({ initial, editingId, onSave, onCancel }: ConnectionFormProps) {
  const [form, setForm] = useState<ConnectionDraft>(initial);
  const [tab, setTab] = useState<Tab>("main");
  const [err, setErr] = useState<string | null>(null);
  const [saving, setSaving] = useState(false);
  const [testing, setTesting] = useState(false);
  const [testRes, setTestRes] = useState<TestConnectionResult | null>(null);
  const [newPropKey, setNewPropKey] = useState("");
  const [newPropVal, setNewPropVal] = useState("");

  const type = (form.type ?? "POSTGRESQL").toUpperCase();
  const isUrlMode = form.connectionMode === "URL" || (type === "ORACLE" && form.oracleConnectBy === "CUSTOM");
  const isOracleTns = type === "ORACLE" && form.oracleConnectBy === "TNS";
  const authModels = AUTH_MODELS[type] ?? AUTH_MODELS.POSTGRESQL;
  const currentAuth = authModels.find(a => a.id === form.authModel) ?? authModels[0];
  const propsEntries = useMemo(() => Object.entries(form.driverProperties ?? {}), [form.driverProperties]);
  const urlPreview = useMemo(() => previewJdbcUrl(form), [form]);

  const setType = (nextType: string) => {
    setForm(f => ({
      ...f,
      type: nextType,
      port: DEFAULT_PORTS[nextType] ?? f.port,
      authModel: nextType === "SQLSERVER" ? "SQL_SERVER" : "NATIVE",
      sslMode: nextType === "MYSQL" ? "REQUIRED" : "verify-full",
      oracleConnectBy: nextType === "ORACLE" ? (f.oracleConnectBy ?? "SERVICE") : f.oracleConnectBy,
    }));
    setTestRes(null);
  };

  const addDriverProp = (k: string, v: string) => {
    const key = k.trim();
    if (!key) return;
    setForm(f => ({ ...f, driverProperties: { ...(f.driverProperties ?? {}), [key]: v } }));
  };

  const removeDriverProp = (k: string) => {
    setForm(f => {
      const next = { ...(f.driverProperties ?? {}) };
      delete next[k];
      return { ...f, driverProperties: next };
    });
  };

  const handleTest = async () => {
    setErr(null);
    setTestRes(null);
    setTesting(true);
    try {
      const res = await apiTestDraftConnection({ ...form, id: editingId ?? undefined, port: Number(form.port || 0) });
      setTestRes(res);
    } catch (e: any) {
      setTestRes({ ok: false, error: e.message });
    } finally {
      setTesting(false);
    }
  };

  const handleSave = async (openAfter: boolean) => {
    setErr(null);
    if (!form.name?.trim()) { setErr("Informe o nome da conexão."); setTab("main"); return; }
    if (isUrlMode) {
      if (!form.jdbcUrl?.trim().toLowerCase().startsWith("jdbc:")) {
        setErr("Informe uma URL JDBC válida começando com jdbc:."); setTab("main"); return;
      }
    } else if (isOracleTns) {
      if (!form.database?.trim()) { setErr("Informe o alias TNS."); setTab("main"); return; }
    } else {
      if (!form.host?.trim()) { setErr("Informe o host."); setTab("main"); return; }
    }
    if (!isUrlMode && currentAuth.needsUser && !form.user?.trim()) {
      setErr("Informe o usuário."); setTab("main"); return;
    }
    setSaving(true);
    try {
      await onSave({ ...form, port: Number(form.port || 0) }, openAfter);
    } catch (e: any) {
      setErr(e.message);
    } finally {
      setSaving(false);
    }
  };

  const tabBtn = (id: Tab, label: string, badge?: string) => (
    <button
      key={id}
      type="button"
      onClick={() => setTab(id)}
      style={{
        padding: "8px 14px",
        fontSize: 13,
        fontWeight: 600,
        border: "none",
        borderBottom: tab === id ? `2px solid ${theme.accent}` : "2px solid transparent",
        background: "transparent",
        color: tab === id ? theme.accent : theme.muted,
        cursor: "pointer",
        display: "flex",
        alignItems: "center",
        gap: 6,
      }}
    >
      {label}
      {badge && <Badge>{badge}</Badge>}
    </button>
  );

  const secretPlaceholder = editingId ? "(mantém a senha atual)" : "(guardada no keychain)";
  const checkStyle: React.CSSProperties = { display: "flex", alignItems: "center", gap: 8, fontSize: 13, fontWeight: 600, marginBottom: 10, cursor: "pointer" };

  return (
    <div>
      <div style={{ display: "flex", alignItems: "center", justifyContent: "space-between", marginBottom: 8 }}>
        <h3 style={{ margin: 0, fontSize: 14, color: theme.text }}>
          {editingId ? `Editando: ${form.name || editingId}` : "Nova conexão"}
        </h3>
        <div style={{ display: "flex", gap: 6 }}>
          {DB_TYPES.map(d => (
            <button
              key={d.id}
              type="button"
              onClick={() => setType(d.id)}
              style={{
                padding: "4px 10px",
                fontSize: 12,
                fontWeight: 600,
                borderRadius: 6,
                border: `1px solid ${type === d.id ? theme.accent : theme.borderStrong}`,
                background: type === d.id ? theme.accentSoft : "#fff",
                color: type === d.id ? theme.accent : theme.text,
                cursor: "pointer",
              }}
            >
              {d.label}
            </button>
          ))}
        </div>
      </div>

      {/* CloudBeaver-style 4 tabs */}
      <div style={{ display: "flex", borderBottom: `1px solid ${theme.border}`, marginBottom: 14 }}>
        {tabBtn("main", "Principal")}
        {tabBtn("ssl", "SSL / TLS", form.ssl || (type === "SQLSERVER" && (form.encrypt === "true" || form.encrypt === "strict")) ? "ON" : undefined)}
        {tabBtn("ssh", "SSH Tunnel", form.sshEnabled ? "ON" : undefined)}
        {tabBtn("props", "Driver Properties", propsEntries.length > 0 ? String(propsEntries.length) : undefined)}
      </div>

      {/* TAB 1: PRINCIPAL */}
      {tab === "main" && (
        <div>
          <div style={{ display: "grid", gridTemplateColumns: "2fr 1fr 1fr", gap: 10 }}>
            <Field label="Nome da conexão">
              <input style={inputStyle} value={form.name ?? ""} onChange={e => setForm(f => ({ ...f, name: e.target.value }))} placeholder="Ex.: Produção Oracle" />
            </Field>
            <Field label="Modo de conexão">
              <select style={inputStyle} value={isUrlMode ? "URL" : "HOST"}
                onChange={e => setForm(f => ({
                  ...f,
                  connectionMode: e.target.value as "HOST" | "URL",
                  oracleConnectBy: e.target.value === "URL" && type === "ORACLE" ? "CUSTOM" : (f.oracleConnectBy === "CUSTOM" ? "SERVICE" : f.oracleConnectBy),
                }))}>
                <option value="HOST">Host / Porta</option>
                <option value="URL">URL JDBC</option>
              </select>
            </Field>
            <Field label="Ambiente">
              <select style={inputStyle} value={form.environment ?? ""} onChange={e => setForm(f => ({ ...f, environment: e.target.value as any }))}>
                <option value="">Padrão</option>
                <option value="DEV">DEV</option>
                <option value="HOMOLOG">HOMOLOG</option>
                <option value="PROD">PROD</option>
              </select>
            </Field>
          </div>

          {isUrlMode ? (
            <Field label="URL JDBC completa">
              <input style={{ ...inputStyle, fontFamily: "monospace" }} value={form.jdbcUrl ?? ""}
                onChange={e => setForm(f => ({ ...f, jdbcUrl: e.target.value }))}
                placeholder={
                  type === "ORACLE" ? "jdbc:oracle:thin:@(DESCRIPTION=(ADDRESS=...)(CONNECT_DATA=(SERVICE_NAME=...)))"
                  : type === "SQLSERVER" ? "jdbc:sqlserver://host:1433;databaseName=master;encrypt=true"
                  : type === "MYSQL" ? "jdbc:mysql://host:3306/app?serverTimezone=UTC"
                  : "jdbc:postgresql://host:5432/postgres?sslmode=require"
                } />
            </Field>
          ) : (
            <div style={{ display: "grid", gridTemplateColumns: "2fr 1fr 1.5fr", gap: 10 }}>
              {!isOracleTns && (
                <>
                  <Field label="Host">
                    <input style={inputStyle} value={form.host ?? ""} onChange={e => setForm(f => ({ ...f, host: e.target.value }))} />
                  </Field>
                  <Field label="Porta">
                    <input style={inputStyle} type="number" value={form.port ?? 0} onChange={e => setForm(f => ({ ...f, port: Number(e.target.value) }))} />
                  </Field>
                </>
              )}
              <Field label={
                type === "ORACLE"
                  ? (form.oracleConnectBy === "SID" ? "SID" : form.oracleConnectBy === "TNS" ? "Alias TNS" : "Service Name")
                  : "Database"
              }>
                <input style={inputStyle} value={form.database ?? ""}
                  onChange={e => setForm(f => ({ ...f, database: e.target.value }))}
                  placeholder={DB_TYPES.find(d => d.id === type)?.dbPlaceholder} />
              </Field>
              {isOracleTns && (
                <Field label="Diretório TNS_ADMIN (tnsnames.ora)">
                  <input style={inputStyle} value={form.tnsAdmin ?? ""}
                    onChange={e => setForm(f => ({ ...f, tnsAdmin: e.target.value }))}
                    placeholder="/caminho/para/network/admin" />
                </Field>
              )}
            </div>
          )}

          {/* Engine-specific Main options */}
          {type === "ORACLE" && (
            <div style={{ display: "grid", gridTemplateColumns: "1fr 1fr 1fr", gap: 10 }}>
              <Field label="Conectar por (Oracle)">
                <select style={inputStyle} value={form.oracleConnectBy ?? "SERVICE"}
                  onChange={e => {
                    const v = e.target.value as "SERVICE" | "SID" | "TNS" | "CUSTOM";
                    setForm(f => ({ ...f, oracleConnectBy: v, connectionMode: v === "CUSTOM" ? "URL" : "HOST" }));
                  }}>
                  <option value="SERVICE">Service Name</option>
                  <option value="SID">SID</option>
                  <option value="TNS">TNS (tnsnames.ora)</option>
                  <option value="CUSTOM">URL JDBC customizada</option>
                </select>
              </Field>
              <Field label="Role (privilégio)">
                <select style={inputStyle} value={form.oracleRole ?? "NORMAL"} onChange={e => setForm(f => ({ ...f, oracleRole: e.target.value }))}>
                  {ORACLE_ROLES.map(r => <option key={r} value={r}>{r}</option>)}
                </select>
              </Field>
              <Field label="Autenticação">
                <select style={inputStyle} value={form.authModel ?? "NATIVE"} onChange={e => setForm(f => ({ ...f, authModel: e.target.value }))}>
                  {authModels.map(a => <option key={a.id} value={a.id}>{a.label}</option>)}
                </select>
              </Field>
            </div>
          )}

          {type === "POSTGRESQL" && (
            <div style={{ display: "grid", gridTemplateColumns: "1fr 1fr 1fr", gap: 10 }}>
              <Field label="Autenticação">
                <select style={inputStyle} value={form.authModel ?? "NATIVE"} onChange={e => setForm(f => ({ ...f, authModel: e.target.value }))}>
                  {authModels.map(a => <option key={a.id} value={a.id}>{a.label}</option>)}
                </select>
              </Field>
              <Field label="Schema padrão (currentSchema)">
                <input style={inputStyle} value={form.currentSchema ?? ""} onChange={e => setForm(f => ({ ...f, currentSchema: e.target.value }))} placeholder="public" />
              </Field>
              <Field label="Application Name">
                <input style={inputStyle} value={form.applicationName ?? ""} onChange={e => setForm(f => ({ ...f, applicationName: e.target.value }))} placeholder="Ponto SQL" />
              </Field>
            </div>
          )}

          {type === "MYSQL" && (
            <div style={{ display: "grid", gridTemplateColumns: "1fr 1fr 1fr", gap: 10 }}>
              <Field label="Autenticação">
                <select style={inputStyle} value={form.authModel ?? "NATIVE"} onChange={e => setForm(f => ({ ...f, authModel: e.target.value }))}>
                  {authModels.map(a => <option key={a.id} value={a.id}>{a.label}</option>)}
                </select>
              </Field>
              <Field label="Server Timezone">
                <input style={inputStyle} value={form.serverTimezone ?? ""} onChange={e => setForm(f => ({ ...f, serverTimezone: e.target.value }))} placeholder="UTC ou America/Sao_Paulo" />
              </Field>
              <Field label="Zero DateTime Behavior">
                <select style={inputStyle} value={form.zeroDateTimeBehavior ?? ""} onChange={e => setForm(f => ({ ...f, zeroDateTimeBehavior: e.target.value }))}>
                  <option value="">Padrão do driver</option>
                  <option value="CONVERT_TO_NULL">CONVERT_TO_NULL</option>
                  <option value="EXCEPTION">EXCEPTION</option>
                  <option value="ROUND">ROUND</option>
                </select>
              </Field>
            </div>
          )}

          {type === "SQLSERVER" && (
            <div style={{ display: "grid", gridTemplateColumns: "1fr 1fr 1fr", gap: 10 }}>
              <Field label="Autenticação">
                <select style={inputStyle} value={form.authModel ?? "SQL_SERVER"} onChange={e => setForm(f => ({ ...f, authModel: e.target.value }))}>
                  {authModels.map(a => <option key={a.id} value={a.id}>{a.label}</option>)}
                </select>
              </Field>
              <Field label="Instance Name (opcional)">
                <input style={inputStyle} value={form.instanceName ?? ""} onChange={e => setForm(f => ({ ...f, instanceName: e.target.value }))} placeholder="SQLEXPRESS" />
              </Field>
              <Field label="Application Intent">
                <select style={inputStyle} value={form.applicationIntent ?? ""} onChange={e => setForm(f => ({ ...f, applicationIntent: e.target.value as any }))}>
                  <option value="">Padrão (ReadWrite)</option>
                  <option value="ReadWrite">ReadWrite</option>
                  <option value="ReadOnly">ReadOnly</option>
                </select>
              </Field>
              {form.authModel === "WINDOWS_NTLM" && (
                <Field label="Domínio Windows (NTLM)">
                  <input style={inputStyle} value={form.domain ?? ""} onChange={e => setForm(f => ({ ...f, domain: e.target.value }))} placeholder="CORP" />
                </Field>
              )}
              {form.authModel === "KERBEROS" && (
                <Field label="Server SPN (Kerberos)">
                  <input style={inputStyle} value={form.serverSpn ?? ""} onChange={e => setForm(f => ({ ...f, serverSpn: e.target.value }))} placeholder="MSSQLSvc/host:1433" />
                </Field>
              )}
            </div>
          )}

          {/* Credentials */}
          {(currentAuth.needsUser || currentAuth.needsPass || isUrlMode) && (
            <div style={{ display: "grid", gridTemplateColumns: "1fr 1fr", gap: 10 }}>
              <Field label={form.authModel === "AZURE_AD_SERVICE_PRINCIPAL" ? "Client ID (Usuário)" : "Usuário"}>
                <input style={inputStyle} value={form.user ?? ""} onChange={e => setForm(f => ({ ...f, user: e.target.value }))} />
              </Field>
              <Field label={form.authModel === "AZURE_AD_SERVICE_PRINCIPAL" ? "Client Secret (Senha)" : "Senha"}>
                <input style={inputStyle} type="password" value={form.password ?? ""} onChange={e => setForm(f => ({ ...f, password: e.target.value }))} placeholder={secretPlaceholder} />
              </Field>
            </div>
          )}

          {/* Behavior / Timeouts */}
          <div style={{ display: "grid", gridTemplateColumns: "1fr 1fr 2fr", gap: 10, marginTop: 4, padding: 10, background: "#f5f5f7", border: `1px solid ${theme.border}`, borderRadius: 8 }}>
            <Field label="Connect timeout (s)">
              <input style={inputStyle} type="number" min={0} value={form.connectTimeout ?? 15} onChange={e => setForm(f => ({ ...f, connectTimeout: Number(e.target.value) }))} />
            </Field>
            <Field label="Query timeout (s, 0=livre)">
              <input style={inputStyle} type="number" min={0} value={form.queryTimeout ?? 0} onChange={e => setForm(f => ({ ...f, queryTimeout: Number(e.target.value) }))} />
            </Field>
            <div style={{ display: "flex", flexDirection: "column", justifyContent: "center", gap: 4 }}>
              <label style={{ ...checkStyle, marginBottom: 0 }}>
                <input type="checkbox" checked={Boolean(form.readOnly)} onChange={e => setForm(f => ({ ...f, readOnly: e.target.checked }))} />
                Somente leitura (Read-only)
              </label>
              <label style={{ ...checkStyle, marginBottom: 0 }}>
                <input type="checkbox" checked={form.autoCommit !== false} onChange={e => setForm(f => ({ ...f, autoCommit: e.target.checked }))} />
                Auto-commit
              </label>
              {type === "MYSQL" && (
                <label style={{ ...checkStyle, marginBottom: 0 }}>
                  <input type="checkbox" checked={Boolean(form.allowPublicKeyRetrieval)} onChange={e => setForm(f => ({ ...f, allowPublicKeyRetrieval: e.target.checked }))} />
                  Allow Public Key Retrieval (MySQL 8+)
                </label>
              )}
              {type === "SQLSERVER" && (
                <label style={{ ...checkStyle, marginBottom: 0 }}>
                  <input type="checkbox" checked={Boolean(form.multiSubnetFailover)} onChange={e => setForm(f => ({ ...f, multiSubnetFailover: e.target.checked }))} />
                  MultiSubnetFailover
                </label>
              )}
            </div>
          </div>
        </div>
      )}

      {/* TAB 2: SSL / TLS */}
      {tab === "ssl" && (
        <div style={{ padding: 12, background: "#f5f5f7", border: `1px solid ${theme.border}`, borderRadius: 8 }}>
          <label style={checkStyle}>
            <input type="checkbox" checked={Boolean(form.ssl)} onChange={e => setForm(f => ({ ...f, ssl: e.target.checked }))} />
            Habilitar criptografia SSL / TLS
          </label>

          {type === "ORACLE" && (
            <div style={{ display: "grid", gridTemplateColumns: "1fr 1fr", gap: 10 }}>
              <Field label="Protocolo Oracle">
                <select style={inputStyle} value={form.ssl ? "TCPS" : (form.sslProtocol ?? "TCP")}
                  onChange={e => setForm(f => ({ ...f, sslProtocol: e.target.value, ssl: e.target.value === "TCPS" }))}>
                  <option value="TCP">TCP (sem TLS)</option>
                  <option value="TCPS">TCPS (TLS/SSL)</option>
                </select>
              </Field>
              <Field label="Oracle Wallet (diretório)">
                <input style={inputStyle} value={form.sslWallet ?? ""} onChange={e => setForm(f => ({ ...f, sslWallet: e.target.value }))} placeholder="/caminho/para/wallet" />
              </Field>
              <Field label="Senha do Wallet / KeyStore">
                <input style={inputStyle} type="password" value={form.sslKeyPassword ?? ""} onChange={e => setForm(f => ({ ...f, sslKeyPassword: e.target.value }))} placeholder={secretPlaceholder} />
              </Field>
              <Field label="TrustStore (JKS/PKCS12)">
                <input style={inputStyle} value={form.sslTrustStore ?? ""} onChange={e => setForm(f => ({ ...f, sslTrustStore: e.target.value }))} placeholder="(opcional)" />
              </Field>
              <Field label="Senha do TrustStore">
                <input style={inputStyle} type="password" value={form.sslTrustPassword ?? ""} onChange={e => setForm(f => ({ ...f, sslTrustPassword: e.target.value }))} placeholder={secretPlaceholder} />
              </Field>
              <Field label="KeyStore (JKS/PKCS12)">
                <input style={inputStyle} value={form.sslKeyStore ?? ""} onChange={e => setForm(f => ({ ...f, sslKeyStore: e.target.value }))} placeholder="(opcional)" />
              </Field>
              <Field label="Server Cert DN (opcional)">
                <input style={inputStyle} value={form.oracleSslServerCertDn ?? ""} onChange={e => setForm(f => ({ ...f, oracleSslServerCertDn: e.target.value }))} placeholder="CN=db.example.com" />
              </Field>
              <div style={{ display: "flex", alignItems: "center" }}>
                <label style={{ ...checkStyle, marginBottom: 0 }}>
                  <input type="checkbox" checked={form.oracleSslServerDnMatch !== false} onChange={e => setForm(f => ({ ...f, oracleSslServerDnMatch: e.target.checked }))} />
                  Verificar DN do servidor (ssl_server_dn_match)
                </label>
              </div>
            </div>
          )}

          {type === "POSTGRESQL" && (
            <div style={{ display: "grid", gridTemplateColumns: "1fr 1fr", gap: 10 }}>
              <Field label="SSL Mode (PostgreSQL)">
                <select style={inputStyle} value={form.sslMode ?? "verify-full"} onChange={e => setForm(f => ({ ...f, sslMode: e.target.value, ssl: e.target.value !== "disable" }))}>
                  <option value="disable">disable (desabilitado)</option>
                  <option value="allow">allow</option>
                  <option value="prefer">prefer</option>
                  <option value="require">require (criptografar sem verificar CA)</option>
                  <option value="verify-ca">verify-ca (verificar CA)</option>
                  <option value="verify-full">verify-full (verificar CA + hostname)</option>
                </select>
              </Field>
              <Field label="Certificado da CA (sslrootcert)">
                <input style={inputStyle} value={form.sslCaCert ?? ""} onChange={e => setForm(f => ({ ...f, sslCaCert: e.target.value }))} placeholder="/caminho/ca.crt" />
              </Field>
              <Field label="Certificado do cliente (sslcert)">
                <input style={inputStyle} value={form.sslClientCert ?? ""} onChange={e => setForm(f => ({ ...f, sslClientCert: e.target.value }))} placeholder="(opcional mTLS)" />
              </Field>
              <Field label="Chave privada do cliente (sslkey PKCS#8)">
                <input style={inputStyle} value={form.sslClientKey ?? ""} onChange={e => setForm(f => ({ ...f, sslClientKey: e.target.value }))} placeholder="(opcional mTLS)" />
              </Field>
              <Field label="Senha da chave privada">
                <input style={inputStyle} type="password" value={form.sslKeyPassword ?? ""} onChange={e => setForm(f => ({ ...f, sslKeyPassword: e.target.value }))} placeholder={secretPlaceholder} />
              </Field>
              <Field label="SSL Factory (opcional)">
                <input style={inputStyle} value={form.sslFactory ?? ""} onChange={e => setForm(f => ({ ...f, sslFactory: e.target.value }))} placeholder="org.postgresql.ssl.NonValidatingFactory" />
              </Field>
            </div>
          )}

          {type === "MYSQL" && (
            <div style={{ display: "grid", gridTemplateColumns: "1fr 1fr", gap: 10 }}>
              <Field label="SSL Mode (MySQL)">
                <select style={inputStyle} value={form.sslMode ?? "REQUIRED"} onChange={e => setForm(f => ({ ...f, sslMode: e.target.value, ssl: e.target.value !== "DISABLED" }))}>
                  <option value="DISABLED">DISABLED</option>
                  <option value="PREFERRED">PREFERRED</option>
                  <option value="REQUIRED">REQUIRED</option>
                  <option value="VERIFY_CA">VERIFY_CA</option>
                  <option value="VERIFY_IDENTITY">VERIFY_IDENTITY</option>
                </select>
              </Field>
              <Field label="Protocolos TLS (enabledTLSProtocols)">
                <input style={inputStyle} value={form.enabledTlsProtocols ?? ""} onChange={e => setForm(f => ({ ...f, enabledTlsProtocols: e.target.value }))} placeholder="TLSv1.2,TLSv1.3" />
              </Field>
              <Field label="Certificado da CA (PEM)">
                <input style={inputStyle} value={form.sslCaCert ?? ""} onChange={e => setForm(f => ({ ...f, sslCaCert: e.target.value }))} placeholder="/caminho/ca.pem" />
              </Field>
              <Field label="Certificado do cliente (PEM)">
                <input style={inputStyle} value={form.sslClientCert ?? ""} onChange={e => setForm(f => ({ ...f, sslClientCert: e.target.value }))} placeholder="(opcional)" />
              </Field>
              <Field label="Chave privada do cliente (PEM)">
                <input style={inputStyle} value={form.sslClientKey ?? ""} onChange={e => setForm(f => ({ ...f, sslClientKey: e.target.value }))} placeholder="(opcional)" />
              </Field>
              <Field label="Senha da chave privada">
                <input style={inputStyle} type="password" value={form.sslKeyPassword ?? ""} onChange={e => setForm(f => ({ ...f, sslKeyPassword: e.target.value }))} placeholder={secretPlaceholder} />
              </Field>
            </div>
          )}

          {type === "SQLSERVER" && (
            <div style={{ display: "grid", gridTemplateColumns: "1fr 1fr", gap: 10 }}>
              <Field label="Encrypt (SQL Server)">
                <select style={inputStyle} value={form.encrypt || (form.ssl ? "true" : "false")}
                  onChange={e => setForm(f => ({ ...f, encrypt: e.target.value as any, ssl: e.target.value === "true" || e.target.value === "strict" }))}>
                  <option value="false">false (sem criptografia obrigatória)</option>
                  <option value="true">true (TLS obrigatório)</option>
                  <option value="strict">strict (TDS 8.0 / TLS 1.3 estrito)</option>
                </select>
              </Field>
              <div style={{ display: "flex", alignItems: "center" }}>
                <label style={{ ...checkStyle, marginBottom: 0 }}>
                  <input type="checkbox" checked={Boolean(form.sslTrustServer)} onChange={e => setForm(f => ({ ...f, sslTrustServer: e.target.checked }))} />
                  Confiar no certificado do servidor (trustServerCertificate)
                </label>
              </div>
              <Field label="HostNameInCertificate">
                <input style={inputStyle} value={form.hostNameInCertificate ?? ""} onChange={e => setForm(f => ({ ...f, hostNameInCertificate: e.target.value }))} placeholder="*.database.windows.net" />
              </Field>
              <Field label="Certificado do servidor (serverCertificate)">
                <input style={inputStyle} value={form.sslCaCert ?? ""} onChange={e => setForm(f => ({ ...f, sslCaCert: e.target.value }))} placeholder="/caminho/server.cer" />
              </Field>
              <Field label="TrustStore (JKS)">
                <input style={inputStyle} value={form.sslTrustStore ?? ""} onChange={e => setForm(f => ({ ...f, sslTrustStore: e.target.value }))} placeholder="(opcional)" />
              </Field>
              <Field label="Senha do TrustStore">
                <input style={inputStyle} type="password" value={form.sslTrustPassword ?? ""} onChange={e => setForm(f => ({ ...f, sslTrustPassword: e.target.value }))} placeholder={secretPlaceholder} />
              </Field>
            </div>
          )}
        </div>
      )}

      {/* TAB 3: SSH TUNNEL */}
      {tab === "ssh" && (
        <div style={{ padding: 12, background: "#f5f5f7", border: `1px solid ${theme.border}`, borderRadius: 8 }}>
          <label style={checkStyle}>
            <input type="checkbox" checked={Boolean(form.sshEnabled)} onChange={e => setForm(f => ({ ...f, sshEnabled: e.target.checked }))} />
            Usar Túnel SSH (port-forwarding local via bastion)
          </label>
          {form.sshEnabled && (
            <>
              <div style={{ display: "grid", gridTemplateColumns: "2fr 1fr 1.5fr", gap: 10 }}>
                <Field label="Host SSH (Bastion)">
                  <input style={inputStyle} value={form.sshHost ?? ""} onChange={e => setForm(f => ({ ...f, sshHost: e.target.value }))} placeholder="bastion.empresa.com" />
                </Field>
                <Field label="Porta SSH">
                  <input style={inputStyle} type="number" value={form.sshPort ?? 22} onChange={e => setForm(f => ({ ...f, sshPort: Number(e.target.value) }))} />
                </Field>
                <Field label="Usuário SSH">
                  <input style={inputStyle} value={form.sshUser ?? ""} onChange={e => setForm(f => ({ ...f, sshUser: e.target.value }))} placeholder="ubuntu" />
                </Field>
              </div>
              <div style={{ display: "grid", gridTemplateColumns: "1fr 1fr", gap: 10 }}>
                <Field label="Método de autenticação SSH">
                  <select style={inputStyle} value={form.sshAuthType ?? "PASSWORD"} onChange={e => setForm(f => ({ ...f, sshAuthType: e.target.value as any }))}>
                    <option value="PASSWORD">Usuário e senha</option>
                    <option value="PUBLIC_KEY">Chave privada (arquivo ou PEM)</option>
                    <option value="AGENT">Chaves padrão (~/.ssh/id_*)</option>
                  </select>
                </Field>
                {form.sshAuthType === "PASSWORD" ? (
                  <Field label="Senha SSH">
                    <input style={inputStyle} type="password" value={form.sshPassword ?? ""} onChange={e => setForm(f => ({ ...f, sshPassword: e.target.value }))} placeholder={secretPlaceholder} />
                  </Field>
                ) : (
                  <Field label="Passphrase da chave (opcional)">
                    <input style={inputStyle} type="password" value={form.sshPassphrase ?? ""} onChange={e => setForm(f => ({ ...f, sshPassphrase: e.target.value }))} placeholder={secretPlaceholder} />
                  </Field>
                )}
              </div>
              {form.sshAuthType === "PUBLIC_KEY" && (
                <>
                  <Field label="Caminho do arquivo de chave privada">
                    <input style={inputStyle} value={form.sshPrivateKeyPath ?? ""} onChange={e => setForm(f => ({ ...f, sshPrivateKeyPath: e.target.value }))} placeholder="~/.ssh/id_ed25519" />
                  </Field>
                  <Field label="Ou cole a chave privada PEM (salva no keychain)">
                    <textarea rows={3} style={{ ...inputStyle, fontFamily: "monospace", fontSize: 12 }}
                      value={form.sshPrivateKey ?? ""} onChange={e => setForm(f => ({ ...f, sshPrivateKey: e.target.value }))}
                      placeholder={editingId ? "(deixe em branco para manter a chave salva)" : "-----BEGIN OPENSSH PRIVATE KEY-----"} />
                  </Field>
                </>
              )}
              <div style={{ display: "grid", gridTemplateColumns: "1fr 1fr 1fr", gap: 10 }}>
                <Field label="Porta local (0 = automática)">
                  <input style={inputStyle} type="number" min={0} value={form.sshLocalPort ?? 0} onChange={e => setForm(f => ({ ...f, sshLocalPort: Number(e.target.value) }))} />
                </Field>
                <Field label="Keep-alive (ms)">
                  <input style={inputStyle} type="number" min={0} value={form.sshAliveIntervalMs ?? 30000} onChange={e => setForm(f => ({ ...f, sshAliveIntervalMs: Number(e.target.value) }))} />
                </Field>
                <Field label="Connect timeout (ms)">
                  <input style={inputStyle} type="number" min={1000} value={form.sshConnectTimeoutMs ?? 15000} onChange={e => setForm(f => ({ ...f, sshConnectTimeoutMs: Number(e.target.value) }))} />
                </Field>
              </div>
            </>
          )}
        </div>
      )}

      {/* TAB 4: DRIVER PROPERTIES */}
      {tab === "props" && (
        <div style={{ padding: 12, background: "#f5f5f7", border: `1px solid ${theme.border}`, borderRadius: 8 }}>
          <div style={{ fontSize: 12, color: theme.muted, marginBottom: 8 }}>
            Propriedades nativas do driver JDBC (sobrescrevem valores padrão). Clique num preset para adicionar:
          </div>
          <div style={{ display: "flex", flexWrap: "wrap", gap: 6, marginBottom: 12 }}>
            {(DRIVER_PRESETS[type] ?? []).map(p => (
              <button
                key={p.key}
                type="button"
                title={p.hint}
                onClick={() => addDriverProp(p.key, p.value)}
                style={{
                  fontSize: 11, padding: "3px 8px", borderRadius: 99,
                  border: `1px solid ${theme.borderStrong}`, background: "#fff", cursor: "pointer",
                  fontFamily: "monospace", color: theme.text,
                }}
              >
                + {p.key}={p.value}
              </button>
            ))}
          </div>

          <div style={{ display: "grid", gridTemplateColumns: "1fr 1fr auto", gap: 8, marginBottom: 10 }}>
            <input style={{ ...inputStyle, fontFamily: "monospace" }} placeholder="propriedade" value={newPropKey} onChange={e => setNewPropKey(e.target.value)} />
            <input style={{ ...inputStyle, fontFamily: "monospace" }} placeholder="valor" value={newPropVal} onChange={e => setNewPropVal(e.target.value)}
              onKeyDown={e => { if (e.key === "Enter") { e.preventDefault(); addDriverProp(newPropKey, newPropVal); setNewPropKey(""); setNewPropVal(""); } }} />
            <Btn type="button" variant="soft" onClick={() => { addDriverProp(newPropKey, newPropVal); setNewPropKey(""); setNewPropVal(""); }}>+ Adicionar</Btn>
          </div>

          {propsEntries.length === 0 ? (
            <div style={{ fontSize: 12, color: theme.muted }}>Nenhuma propriedade customizada configurada.</div>
          ) : (
            <div style={{ display: "flex", flexDirection: "column", gap: 6 }}>
              {propsEntries.map(([k, v]) => (
                <div key={k} style={{ display: "grid", gridTemplateColumns: "1fr 1fr auto", gap: 8, alignItems: "center" }}>
                  <code style={{ fontSize: 12, padding: "6px 8px", background: "#fff", border: `1px solid ${theme.border}`, borderRadius: 6 }}>{k}</code>
                  <input style={{ ...inputStyle, fontFamily: "monospace", fontSize: 12 }} value={v} onChange={e => addDriverProp(k, e.target.value)} />
                  <Btn type="button" variant="danger" onClick={() => removeDriverProp(k)}>✕</Btn>
                </div>
              ))}
            </div>
          )}
        </div>
      )}

      {/* Live JDBC URL preview */}
      <div style={{
        marginTop: 12, padding: "8px 10px", background: "#1d1d1f", color: "#a1a1a6",
        borderRadius: 6, fontSize: 11, fontFamily: "monospace", wordBreak: "break-all",
      }}>
        <span style={{ color: "#6e6e73", marginRight: 6 }}>JDBC:</span>{urlPreview}
      </div>

      {testRes && (
        <div style={{
          marginTop: 8, padding: "8px 12px", borderRadius: 6, fontSize: 12,
          background: testRes.ok ? "#dcfce7" : theme.dangerSoft,
          color: testRes.ok ? theme.ok : theme.danger,
        }}>
          {testRes.ok
            ? `Conexão OK · ${testRes.product ?? type}${testRes.version ? " (" + testRes.version.split("\n")[0] + ")" : ""}${testRes.elapsedMs != null ? " · " + testRes.elapsedMs + " ms" : ""}`
            : `Falha ao conectar: ${testRes.error}`}
        </div>
      )}

      <ErrorBanner msg={err} />

      <div style={{ display: "flex", gap: 8, marginTop: 12 }}>
        <Btn type="button" variant="ghost" disabled={testing || saving} onClick={handleTest}>
          {testing ? "Testando…" : "Testar conexão"}
        </Btn>
        <div style={{ flex: 1 }} />
        <Btn type="button" variant="ghost" disabled={saving} onClick={onCancel}>Cancelar</Btn>
        <Btn type="button" variant="soft" disabled={saving} onClick={() => handleSave(false)}>
          {editingId ? "Salvar alterações" : "Salvar"}
        </Btn>
        <Btn type="button" disabled={saving} onClick={() => handleSave(true)}>
          {saving ? "Salvando…" : "Salvar e abrir"}
        </Btn>
      </div>
    </div>
  );
}
