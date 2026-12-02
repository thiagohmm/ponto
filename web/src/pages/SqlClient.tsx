export function SqlClientPage() {
  return (
    <div className="card" style={{ maxWidth: 720 }}>
      <p>
        Cliente SQL local no estilo SQL Developer / DBeaver. Roda <strong>na sua máquina</strong> —
        as queries não passam pelo servidor do Ponto.
      </p>
      <p className="muted">
        Suporta <strong>Oracle, PostgreSQL, MySQL e SQL Server</strong> via JDBC. Baixe o JAR
        (Java 17+), rode localmente e conecte-se direto ao seu banco — seus dados ficam com você.
      </p>
      <div className="row actions" style={{ marginTop: 16, gap: 12, flexWrap: "wrap" }}>
        <a className="btn primary" href="/downloads/ponto-tools.jar" download="ponto-tools.jar">
          Baixar ponto-tools.jar
        </a>
        <a className="btn" href="http://127.0.0.1:1990" target="_blank" rel="noreferrer">
          Abrir UI local
        </a>
      </div>
      <h2 style={{ marginTop: 28, fontSize: "1.05rem" }}>Como usar</h2>
      <ol className="muted" style={{ lineHeight: 1.7, paddingLeft: 20 }}>
        <li>Instale um JDK 17+ (<code>java -version</code>).</li>
        <li>
          No terminal: <code>java -jar ponto-tools.jar</code>
          <span className="muted"> (o mesmo JAR também traz o cliente HTTP — ver aba HTTP)</span>
        </li>
        <li>Na UI, adicione uma conexão (host, porta, database, usuário e senha).</li>
        <li>
          Senha fica no keychain do sistema (macOS Keychain, Windows Credential Manager,
          Linux libsecret) — nunca em arquivo. Sem keychain, fica em <code>passwords.json</code>{" "}
          com permissões 600, ao lado de <code>connections.json</code>.
        </li>
      </ol>
      <h2 style={{ marginTop: 24, fontSize: "1.05rem" }}>Recursos</h2>
      <p className="muted" style={{ lineHeight: 1.7 }}>
        Editor SQL com múltiplas statements, navegação de schemas/tabelas/views, grid de dados
        editável (inline edit, inserção e exclusão), export para CSV/JSON.
      </p>
      <h2 style={{ marginTop: 24, fontSize: "1.05rem" }}>Onde fica</h2>
      <p className="muted" style={{ lineHeight: 1.7 }}>
        Cache local: <code>~/.local/share/ponto-sql/</code> (ou <code>%LOCALAPPDATA%\ponto-sql</code>{" "}
        no Windows). Conexões em <code>connections.json</code>.
      </p>
      <p className="muted" style={{ marginTop: 12 }}>
        Porta alternativa: <code>java -jar ponto-tools.jar --sql-port=9090</code>
        {" · "}
        Sem abrir o browser: <code>--no-open</code>
        {" · "}
        Só SQL (sem HTTP): <code>--no-http</code>
      </p>
    </div>
  );
}
