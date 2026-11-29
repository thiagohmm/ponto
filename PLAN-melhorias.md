# Plano de melhorias (Bloco A: HikariCP · Bloco B: HttpTool)

## Bloco A — PostgreSQL e concorrência

Objetivo: substituir a conexão JDBC única + lock global (`synchronized(lock)`)
por HikariCP com transações independentes por operação, sem Hibernate/Spring Data.

- [ ] `pom.xml`: adicionar `com.zaxxer:HikariCP` (`${hikari.version}` 5.1.0).
- [ ] `Db.java`:
  - `HikariDataSource` compartilhado (root + `forCompany`), pool configurável
    (`PONTO_POOL`, padrão 5), timeout 30s, conexões de até 30 min.
  - `connectionInitSql` com `SET TIME ZONE '<tz>'; SET statement_timeout = 60000`
    por conexão do pool (cada conexão recuperada mantém a sessão).
  - `transaction(Supplier)` com conexão por operação (ThreadLocal): aninhamento
    participa da mesma transação; commit/rollback automático; conexão devolvida
    ao pool. Sem lock global.
  - `conn()` passa a devolver a conexão ligada à transação atual (lança
    `IllegalStateException` fora dela).
  - `healthy()`, `version()`, `exec()`, `vacuum()`, `cfg/setCfg`, `hasTable`,
    `migrationVersion`: via transação/conexão do pool.
  - `close()` fecha o pool; conexões curtas/expiras são descartadas pelo Hikari.
- [ ] Cadeia de stores: remover `synchronized (lock)` de todos os métodos
      públicos (transform programado, verificado por compilação); cada método
      passa a envolver seu corpo em `db.transaction(() -> ...)`.
      Atomicidade por operação preservada (transação por método, junção quando
      chamado dentro de outra transação).
- [ ] `Service`, `Files` (construtor compatível) e testes continuam iguais.
- [ ] Bloqueios específicos no banco: revisões de concorrência
      (`revision`, `WHERE revision=?`) e FK CASCADE permanecem; nenhuma chave
      nova de lock em memória.
- [ ] Testes: `mvn -B verify` com Postgres de teste (Docker).

## Bloco B — Segurança do cliente HTTP

Objetivo: proteger as rotas `/api/*` do `HttpTool` além do loopback.

- [ ] Token de execução: gerado na inicialização (`TokenUtil` — 32 bytes,
      base64url); guardado em memória; enviado para a UI no próprio HTML
      (`window.__PONTO_TOKEN__`) e exigido como header `X-Ponto-Token` em todas
      as rotas `/api/*` (ex.: `/api/health` também). Requisições sem token
      recebem 403. O token nunca aparece no stdout além de uma linha
      resumida (fingerprint).
- [ ] Validação de `Origin` e `Host`: em requisições `/api/*`, se houver
      `Origin`, seu host:porta precisa ser o próprio servidor
      (127.0.0.1 ou localhost, porta atual); `Host` precisa ser
      127.0.0.1/localhost:porta (WSL2: origem do browser do Windows
      `localhost` é aceita). Requisições com Origin/Host estranhos recebem 403.
- [ ] Credenciais em arquivo com permissões restritas: `RemoteSync` salva
      `remote.json` com permissões 600 (POSIX) e diretório 700.
- [ ] Respostas em streaming com limite de tamanho:
      `HttpExecutor` usa `BodyHandlers.ofInputStream()`; lê o corpo com limite
      (`maxBytes`, padrão 8 MB, `--max-bytes` / campo `maxBytes` na requisição);
      corpos maiores são truncados e marcados (`truncated: true`,
      `truncatedBytes`) em vez de carregados em memória.
- [ ] UI: chamadas `/api/*` passam a incluir `X-Ponto-Token`; tratado token
      ausente (403) com mensagem.
- [ ] Testes: `http-tool` (`HttpSecurityTest`) + `mvn -B verify` no projeto raiz.
