# Plano de Melhorias — ponto/

> Atualizado em 2026-07-25 — **Blocos A e B implementados e commitados** (9d360d3).

## Bloco A — HikariCP + Transações (Alta) ✅

**Problema:** a camada de dados usava uma única conexão JDBC compartilhada e
`synchronized` global — não escalável e sem transações reais.

**Implementação:**
- `pom.xml`: HikariCP 5.1.0
- `Db.java`: `HikariDataSource` (padrão 5 conexões; `PONTO_POOL` para override),
  com `connectionTimeout=30s`, `idleTimeout=60s`, `maxLifetime=30min`,
  keepalive de 30s, `TIME ZONE` por conexão e `statement_timeout=60s`.
  API de transação: `db.transaction(() -> {...})` (commit implícito, rollback
  em exceção, join de transação aninhada).
- Todos os stores refatorados para `db.transaction(...)` (136 pontos):
  `Files`, `NotesStore`, `CompaniesStore`, `KanbanStore`, `VaultStore`, `Diario`,
  `TimesheetApp`, `HttpClientStore`, `Repo`.
- Deadlock resolvido removendo `synchronized(lock)` dos caminhos de leitura
  puros (`Service.forCompany`, `extraOffDays`, `rawWho`, `who`, `config`,
  `diarioSnapshot`, etc.) — restam apenas guardas de inicialização preguiçosa.
- 98 testes passam; WebTest roda em 2,8s (antes: 121s).

## Bloco B — Segurança do HTTP Client (Alta) ✅

**Problema:** o cliente HTTP local era exposto: sem token de execução, Host/Origin
podiam ser forjados, corpos podiam ser bufferizados sem limite e `remote.json`
incluía senha em arquivo world-readable.

**Implementação:**
- `TokenUtil`: token aleatório por processo (32 bytes, 43 chars base64url),
  injetado na página servida e exigido em todos os `/api/*` via `X-Ponto-Token`
  (comparação constant-time).
- `SecurityGuard`: Host deve ser loopback na porta, Origin (quando presente)
  deve ser loopback http na mesma porta. O quebrar esses dois pontos impede
  DNS rebinding e CSRF.
- `HttpExecutor`: lê corpos em streaming (`ofInputStream`), com `--max-bytes`
  (flag do CLI e campo do request; padrão 8 MiB, máximo 64 MiB). Corpos
  truncados recebem `truncated: true` + `truncatedBytes`; UI exibe aviso.
- `RemoteSync`: `remote.json` escrito com permissões `600` e diretório `700`
  em POSIX.
- `HttpSecurityTest` (7 testes): guard de loopback, Origin, token de API,
  permissões de arquivo, truncamento em streaming.
