import { ToolPage } from "./ToolPage";

const ICON_SQL = "M5 12h14M5 5h14M5 19h14M9 5v14M15 5v14";

export function SqlClientPage() {
  return (
    <ToolPage
      iconPath={ICON_SQL}
      kicker="Cliente SQL local"
      title="Ponto Tools · SQL"
      tagline="No estilo SQL Developer / DBeaver — roda na sua máquina."
      description="Suporta Oracle, PostgreSQL, MySQL e SQL Server via JDBC. As queries nunca passam pelo servidor do Ponto — seus dados ficam com você. O mesmo JAR também traz o cliente HTTP (ver aba HTTP)."
      badges={["Roda na sua máquina", "Java 17+", "4 bancos via JDBC"]}
      downloadHref="/downloads/ponto-tools.jar"
      localUrl="http://127.0.0.1:1990"
      localPort={1990}
      featuresTitle="Recursos"
      features={[
        {
          icon: "M8 4h8l1 3H7zM5 8h14v12H5zM9 12h6",
          title: "Editor SQL",
          desc: "Múltiplas statements, autocomplete e navegação de schemas/tabelas/views.",
        },
        {
          icon: "M4 6h16M4 12h16M4 18h10",
          title: "Grid editável",
          desc: "Inline edit, inserção e exclusão direto no resultado da query.",
        },
        {
          icon: "M12 4v12M8 12l4 4 4-4M5 20h14",
          title: "Export CSV / JSON",
          desc: "Exporte o resultado em CSV ou JSON sem sair da UI local.",
        },
        {
          icon: "M6 10h12v11H6zM9 10V7a3 3 0 0 1 6 0v3",
          title: "Senhas no keychain",
          desc: "macOS Keychain, Windows Credential Manager ou libsecret — nunca em arquivo.",
        },
      ]}
      stepsTitle="Como usar"
      steps={[
        { title: "Instale um JDK 17+", desc: "Confira com `java -version`." },
        { title: "Baixe e rode", desc: "`java -jar ponto-tools.jar` (o mesmo JAR também traz o cliente HTTP — ver aba HTTP)." },
        { title: "Adicione uma conexão", desc: "Host, porta, database, usuário e senha. A senha vai para o keychain do sistema." },
        { title: "Conecte-se e consulte", desc: "Execute queries direto no banco — a conexão nunca passa pelo servidor do Ponto." },
      ]}
      pathsTitle="Onde fica"
      paths={[
        { label: "Cache local", value: "~/.local/share/ponto-sql/ (ou %LOCALAPPDATA%\\ponto-sql no Windows)" },
        { label: "Conexões", value: "connections.json" },
        { label: "Senhas (sem keychain)", value: "passwords.json (permissões 600)" },
      ]}
      flagsTitle="Flags úteis"
      flags={[
        { flag: "--sql-port=9090", desc: "porta alternativa da UI SQL" },
        { flag: "--no-open", desc: "não abre o browser automaticamente" },
        { flag: "--no-http", desc: "só SQL (sem HTTP)" },
      ]}
      note={
        <>
          <h3>Privacidade</h3>
          <p className="muted" style={{ lineHeight: 1.6 }}>
            O cliente SQL roda inteiramente na sua máquina: nenhuma query, tabela ou dado passa
            pelo servidor do Ponto. O JAR é um binário independente do servidor; a collection
            HTTP (aba HTTP) é a única parte sincronizada com o banco desta empresa.
          </p>
        </>
      }
    />
  );
}
