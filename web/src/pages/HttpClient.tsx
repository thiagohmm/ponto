import { ToolPage } from "./ToolPage";

const ICON_HTTP = "M4 8h16M4 16h16M8 4v16M16 4v16";

export function HttpClientPage() {
  return (
    <ToolPage
      iconPath={ICON_HTTP}
      kicker="Cliente HTTP local"
      title="Ponto Tools · HTTP"
      tagline="No estilo Postman/Bruno — roda na sua máquina."
      description="A requisição não passa pelo servidor do Ponto — assim alcança APIs só acessíveis da sua rede, VPN ou localhost. O mesmo JAR também traz o cliente SQL (ver aba SQL)."
      badges={["Roda na sua máquina", "Java 17+", "Collection por empresa"]}
      downloadHref="/downloads/ponto-tools.jar"
      localUrl="http://127.0.0.1:1984"
      localPort={1984}
      featuresTitle="Recursos"
      features={[
        {
          icon: "M8 4h8l1 3H7zM5 8h14v12H5zM9 12h6",
          title: "Collection",
          desc: "Requisições organizadas por pasta, com variáveis de ambiente e históricos locais.",
        },
        {
          icon: "M13 2L3 14h7l-1 8 10-12h-7l1-8z",
          title: "Enviadas localmente",
          desc: "A chamada sai da sua máquina — alcançáveis atrás de VPN, rede local ou localhost.",
        },
        {
          icon: "M4 7h16M4 12h16M4 17h10",
          title: "Import/Export",
          desc: "Curls importados viram collection; exportação em massa e sincronização com o banco.",
        },
        {
          icon: "M12 3l7 4v6c0 4.5-3 7.5-7 8-4-.5-7-3.5-7-8V7l7-4z",
          title: "Dados privados",
          desc: "A collection fica no Postgres desta empresa (via ☁ Sync); o cache é só local.",
        },
      ]}
      stepsTitle="Como usar"
      steps={[
        { title: "Instale um JDK 17+", desc: "Confira com `java -version`. No WSL, use o Java do próprio WSL." },
        { title: "Baixe e rode", desc: "`java -jar ponto-tools.jar` — a tela e o sistema são mantidos ligados enquanto a UI HTTP estiver aberta." },
        { title: "Clique em ☁ Sync: URL", desc: "Cole `https://ponto-thiagohmm1.us1.pitunnel.net`, usuário/senha do Ponto e o companyId da empresa ativa, depois Baixar / Enviar." },
      ]}
      pathsTitle="Onde fica"
      paths={[
        { label: "Fonte da verdade", value: "http_client_collection · Postgres (por empresa)" },
        { label: "Cache local", value: "~/.local/share/ponto-http/" },
        { label: "Importados", value: "curl → Postgres" },
      ]}
      flagsTitle="Flags úteis"
      flags={[
        { flag: "--port=9090", desc: "porta alternativa da UI HTTP" },
        { flag: "--no-open", desc: "não abre o browser automaticamente" },
        { flag: "--no-keep-screen-on", desc: "não mantém tela ligada" },
      ]}
      note={
        <>
          <h3>Windows e WSL2</h3>
          <p className="muted" style={{ lineHeight: 1.6 }}>
            Enquanto o JAR estiver rodando no Windows ou WSL2, a tela e o sistema são mantidos
            ligados automaticamente (restaurado ao sair com <code>Ctrl+C</code>). Se a API estiver
            no Windows via WSL2, use a opção <em>localhost → Windows</em>; o browser do Windows
            abre sozinho ao subir o JAR.
          </p>
        </>
      }
    />
  );
}
