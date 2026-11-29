# Plano de Melhorias — ponto/

> Atualizado em 2026-07-25 — Blocos A e B implementados e commitados (6a112af).

## Bloco A — HikariCP + Transações (Alta) ✅

- `pom.xml`: HikariCP 5.1.0
- `Db.java`: pool (padrão 5 conexões; `PONTO_POOL`), timeouts, keepalive,
  `TIME ZONE`/`statement_timeout` por conexão, API `db.transaction(() -> {...})`.
- 136 pontos `synchronized(lock)` migrados para transações.
- Deadlock removido removendo `synchronized` dos caminhos de leitura puros.
- 98 testes passam; WebTest em 2,8s (antes 121s).

## Bloco B — Segurança do HTTP Client (Alta) ✅

- `TokenUtil`: token por processo, injetado na página, exigido em `/api/*`.
- `SecurityGuard`: Host/Origin loopback na porta.
- `HttpExecutor`: streaming com `--max-bytes` (padrão 8 MiB), flag `truncated`.
- `RemoteSync`: `remote.json` 600 + diretório 700.

## Bloco C — Resumo diário resiliente (Alta) ✅

A1 da análise arquitetural: separar snapshot, chamada à IA e persistência em
`gerarResumoDiario`; liberar lock antes de Ollama; salvar hash/versão dos fatos
usados.

- `DiarioApp.gerarResumo` decomposto em três fases (captura → IA → persistência).
- `day_digest` ganha coluna `facts_hash` (SHA-256 dos fatos) para detectar
  resumo desatualizado em relação aos fatos atuais.
- Teste: assistência lenta não impede registrar ponto; resumo preserva fatos da captura.

## Bloco D — Exclusão de empresa com digest (Alta) ✅

A3: apagar `day_digest` dentro da mesma transação da exclusão (digest é dado
derivado, reapresentado; pontos/notas/cartões/cofre já bloqueiam).

## Bloco E — DayClassification tipado (Alta) ✅

A2: enum `DayKind` + record `DayClassification` (kind, label, workDay).
Substitui a classificação por prefixo de string, que estava quebrada
(`startsWith("weekend")` nunca casa com "fim de semana"; `"holiday:"` nunca
casa com "feriado: ").

## Bloco F — Intervalos com vizinhos de data (Alta) ✅

A4: sobreposição validada como intervalo de datas/horas e cruzando fronteiras
de dia (entrada do dia anterior que atravessa meia-noite e batida do dia).

## Bloco G — Restore em banco temporário (Média)

A17: restaurar em banco temporário, verificar e só então promover; preservar
backup do banco anterior.

## Bloco H — Anexos: CompanyId obrigatório (Média) ✅

A9 feito: `Files` agora exige `companyId` em todas as operações por ID e de
pai (`must`, `download`, `remove`, `state`, `list`, `statesForNote`,
`namesByNotes`, `add`, `addForCard`, `scheduleNoteDeletion`...) e valida o
vínculo por join (`note_file` → `note`, `kanban_card_file` → `kanban_card`).
Testado por `AttachmentCompanyScopeTest` (acesso cruzado recusado).

## Bloco I — Modo aberto explícito (Média) ✅

A16: exigir modo aberto explicitamente ou limitar bind local quando sem
autenticação; definir proxy confiável.

- **Proxy confiável** (`ponto.controller.TrustedProxy`): lista configurada por
  `PONTO_TRUSTED_PROXIES` (IPs/CIDRs separados por vírgulas); loopback é sempre
  confiável por padrão. `X-Forwarded-For`, `X-Forwarded-Proto` e `Forwarded`
  só são honrados de peers confiáveis; de peers não confiáveis, a aplicação usa
  o esquema/IP da conexão direta. `Auth.secure()` e `client()` usam a mesma
  regra — o rate limit de login e o cookie `Secure` não podem ser falsificados.
- **Modo aberto explícito**: sem credenciais configuradas, a aplicação binda
  `127.0.0.1` por padrão; `PONTO_OPEN_MODE=1` (+ `PONTO_HOST` opcional)
  libera o bind em `0.0.0.0`. `Web.bindPolicy()` é função pura testável.
- `/api/health` reporta `auth: true/false`; o startup imprime o modo ativo.
- Testes: `OpenModeTest` (bind policy, health flag) e `TrustedProxyTest`
  (loopback/CIDR, cabeçalho falsificado ignorado → rate limit dispara,
  Secure cookie só de proxy confiável). `.env.example` e `docs/backend.md`
  documentam as novas variáveis. Commit `ee84f98`.
