# Backend (Java 25)

> ⚠️ **REGRA**: mudou uma rota, um comportamento de `PontoApplication`, o schema ou uma variável de ambiente? Atualize este arquivo e os diagramas [03-backend-camadas](diagramas/03-backend-camadas.puml), [04](diagramas/04-sequencia-lancamento.puml), [05](diagramas/05-sequencia-login.puml) e [07](diagramas/07-er-modelo-dados.puml) **no mesmo PR**.

## Como rodar

```sh
mvn -o package          # JAR gordo em target/ponto.jar
./ponto                 # menu do terminal
./ponto --serve         # API + web em $PONTO_PORT (padrão 8090)
./ponto --check-db      # testa conexão e migrações e sai
```

Requisitos: Java 25, PostgreSQL rodando. Maven só serve para compilar.

## Camadas (e o que pode/deve chamar o quê)

![Camadas do backend](diagramas/img/backend-camadas.svg)

| Pacote | Papel | Regras |
|---|---|---|
| `ponto` (raiz) | `Main` (entrada), `HealthCheck`, `Ver` | Mantém o contrato de entrada do JAR (`ponto.Main`). |
| `domain` | `model` (records + regras puras, um subpacote por subdomínio: `common`, `timesheet`, `notes`, `kanban`, `documents`, `vault`, `tickets`, `company`, `diario`, `search`, `alerts`, `graph`) e `exception` (`Bad`, `NotFound`, `Conflict`, `NeedConfirm`, `VaultSealed`, `StorageFailure`, `Problema`, `Eof`) | Zero dependências de frameworks ou camadas externas. |
| `application` | `port.in` (`CompanyScope` + Commands/Queries CQRS), `port.out` (repositórios, storage, AI, export, transação, cache) e `usecase` (Interactors CQRS) | Depende **apenas** de `domain` e JDK. Testável em memória sem banco (`PureUseCaseUnitTest`). |
| `adapter.in` | `web` (`Web`, `Auth`, `TrustedProxy`, `Json`, `Json3`, `*Routes`) e `cli` (`App`, `In`, `Out`) | Fala **apenas** com `application.port.in` e `domain` — nunca importa `adapter.out`. |
| `adapter.out` | `persistence` (`Db`, `Migrations`, `Repo`, `*Store`, `Files`, `Diario`), `storage` (`Minio`), `ai` (`Assist`, `Embedder`), `export` (`Pdf`, `Xls`, `Csv`, `ReportExportAdapter`, `VaultFileAdapter`), `cache` (`ReadCache`) | Implementa `application.port.out`; único lugar com SQL, S3, Ollama e geração de arquivos. |
| `bootstrap` | `PontoApplication` (Composition Root) + uma classe de wiring por contexto (`TimesheetWiring`, `CompanyWiring`, …) | Único ponto que conhece `adapter.out` e `application.usecase` para montar o grafo de dependências por `companyId`. |

## Ciclo de vida de uma requisição HTTP

![Sequência de lançamento](diagramas/img/sequencia-lancamento.svg)

1. **`app.before`** (`adapter/in/web/Web.java`) roda para toda requisição:
   - gera `X-Request-ID`, aplica headers de segurança (CSP, HSTS, nosniff, frame-deny…);
   - em `/api/*` (exceto `/api/health` e `POST /api/login`) exige cookie de sessão (`auth.require()` → 401);
   - exige `companyId` na query (catalogo de empresas e taxonomy são exceção) e cria `PontoApplication.forCompany(id)` guardado como atributo da requisição.
2. O handler do endpoint pega `service(ctx)` e delega.
3. Erros de negócio viram JSON: `NeedConfirm` → **409 com `need`** (o frontend pergunta e reenvia com a flag de confirmação), `Conflict`/`NotFound` → 409/404, `Bad` → 400, `Problema` → 400 genérico (mensagem não vaza detalhe), exceção inesperada → 500 com `requestId`.
4. `app.after` força `Cache-Control: no-store` em tudo menos `/assets` (que é imutável, com hash no nome).

### Endpoints principais

| Método e rota | O que faz |
|---|---|
| `GET /api/health` | Saúde: banco, storage, versão, auth — usado pelo Docker |
| `POST/GET/PUT/DELETE /api/login · /api/me · /api/logout` | Sessão |
| `GET /api/home` | Resumo do painel (dia atual, saldo, abertura) |
| `GET/POST /api/entries`, `GET/PUT/DELETE /api/entries/{id}` | Registros de ponto; `GET ?q=` busca na justificativa (case/acento-insensitive, multitermo: todos os termos em qualquer ordem), `?from=`/`?to=` restringem ao período |
| `DELETE /api/days/{dia}`, `PUT /api/days/{dia}/falta · /normal` | Dia inteiro (apagar, falta, "dia normal") |
| `GET /api/day · /api/holiday · /api/bank · /api/sum` | Dia, feriado, banco de horas, resumo. `/api/bank[?ym=]` devolve o saldo do período de acúmulo da empresa (`period`: `continuous\|monthly\|bimonthly\|quarterly\|semiannual\|annual`) com `periods` — o histórico de saldos por bloco (contínuo: um único período desde o primeiro registro) |
| `GET /api/export/{kind}` | `pdf` / `xls` / `csv` (anexo) |
| `GET/PUT /api/config` | Nome do usuário, dias de folga, jornada, vacuum |
| `GET/POST/PUT/DELETE /api/companies(…)` | CRUD de empresas + ativação |
| `web/src/api.ts` ↔ `NoteRoutes` / `KanbanRoutes` / `DiarioRoutes` / `AssistRoutes` | Notas, tags, pastas, anexos, kanban, diário, sugestões IA |
| `GET /api/notes/search?q=&mode=text\|hybrid\|semantic` | Busca textual, semântica ou híbrida (merge texto + vetores) |
| `GET /api/notes/{id}/revisions` · `GET /api/notes/{id}/revisions/{rid}` · `POST /api/notes/{id}/revisions/{rid}/restore` | Histórico da nota: listar, ver e restaurar uma revisão |
| `GET/POST/PUT/DELETE /api/note-templates(…)` | Templates de nota por empresa (CRUD) |
| `GET /api/notes/{id}/links` · `GET /api/notes/{id}/backlinks` | Links saindo da nota e links chegando nela |
| `GET/POST /api/tickets` · `PUT/DELETE /api/tickets/{id}` · `PATCH /api/tickets/{id}/status` | Chamados de suporte por empresa (`SupportTicketRoutes`), com filtros (`q`, `status`, `system`) e vínculos opcionais para Nota e Card do Kanban |
| `GET /api/search?q=` | Pesquisa global `Ctrl`/`Cmd`+K: unifica notas, chamados, cartões kanban (título/corpo), documentos e registros de ponto em uma só consulta; devolve `{hits: SearchHit[]}` onde cada hit é `{kind, id, title, subtitle, route}` (`SearchHit`, `domain/model/search`) |
| `GET /api/snippets` | Lista estática de snippets SQL compartilhada entre a web e o cliente SQL; devolve `{snippets: [{label, sql}]}`. Origem: `ponto.domain.model.common.Snippets.CATALOG` |
| `GET /api/alerts` | Central de alertas por empresa: chamado antigo, tarefa vencida/parada, bloqueio aberto, saldo negativo, falha de sincronização e documento pendente. Devolve `{alerts: Alert[], settings}` com severidade, rota e quando; regras em `domain/model/alerts/AlertRules` |
| `PUT /api/alerts/settings` | Persiste os limiares da empresa (`ticketDays`, `cardStuckDays`, `blockDays` — inteiros 1–365, todos obrigatórios) na tabela `cfg` (chaves `alerts.*`) |
| `GET /api/graph` | Grafo de conhecimento: `?kinds=` CSV (`note,card,ticket,doc,note-file,card-file,tag,doc-tag`; vazio = todos), `?limit=` 50–1000 (padrão 500). Devolve `{nodes, edges, truncated}` — nós deduplicados, arestas órfãs descartadas, corte por grau determinístico (`domain/model/graph/GraphAssembler`) |

**Pesquisa global** (`SearchRoutes`, `SearchProvider`/`GlobalSearchInteractor`): `/api/search` agrega os cinco query existentes (nota, ticket, kanban, documento, registro de ponto) e retorna os hits classificados por domínio. Cartões casam **todos os termos** da consulta no título **ou** corpo (case/acento-insensitive, como as notas); as colunas do kanban são carregadas uma vez por busca. Registros de ponto casam **todos os termos** na justificativa com o mesmo fold SQL de `/api/entries?q=` (case/acento-insensitive, multitermo); o título do hit traz o dia do registro e a rota é `/registros?dia=<iso>&entry=<id>` (máx. 25 hits). A navegação ao selecionar é **só do frontend web** (`/notas/:id`, `/chamados?ticket=<id>`, `/kanban?card=<id>`, `/documentos?doc=<id>` — este abre a preview do arquivo; `/registros?dia=…&entry=…` filtra o dia e destaca a linha); HTTP, conexões e snippets não têm rota na web → mostram "disponível no cliente local" (HTTP devolve **um hit por requisição** da collection, matching local no browser). Os **snippets** ficam em `Snippets.CATALOG` no backend e devem ser mantidos em sync com o `SNIPPETS` de `web-sql`: o teste `SnippetsDriftTest` (`test/ponto/domain/model/`) lê o literal TypeScript e compara as duas listas, então a divergência quebra a build.

**Ao criar ou mudar um endpoint: atualize também `web/src/api.ts` e `web/src/types.ts`** (os tipos TypeScript são espelhados à mão).

## Autenticação (Auth.java)

![Sequência de login](diagramas/img/sequencia-login.svg)

- Credenciais vêm de `PONTO_WEB_USER` + `PONTO_WEB_PASSWORD` (definidos **juntos**; se nenhum existir, auth é `null` e a web fica aberta — uso local).
- Modo aberto: sem credenciais a aplicação binda `127.0.0.1` por padrão; para expor
  explicitamente sem login, defina `PONTO_OPEN_MODE=1` (e opcionalmente `PONTO_HOST`).
- Proxy confiável: `X-Forwarded-For`/`X-Forwarded-Proto`/`Forwarded` só são honrados
  de peers confiáveis (loopback por padrão; amplie com `PONTO_TRUSTED_PROXIES`, IPs/CIDRs
  separados por vírgulas). De peers não confiáveis, os headers são ignorados e o
  IP/esquema usados vêm da conexão direta.
- Login: rate limit de 5 tentativas/IP em 60 s, comparação em tempo constante (`slowEquals`), token aleatório de 32 bytes em **memória** (TTL 7 dias, renovado a cada uso).
- Cookie `ponto_session`: `HttpOnly; SameSite=Lax; Secure` quando HTTPS (detectado por `X-Forwarded-Proto` de proxy confiável ou pelo esquema direto).
- Reiniciar o processo encerra todas as sessões (não há tabela de sessão).
- Logout: remove o token e apaga o cookie.

## Banco de dados

![Modelo de dados](diagramas/img/er-modelo-dados.svg)

- **Uma conexão JDBC** aberta por `Db.open`; todas as empresas compartilham conexão e `lock`.
- Migrações versionadas em `adapter/out/persistence/Migrations.java` (`VERSION = 17`): a new installation creates the full schema in one transaction; **each step advances exactly one version** (v11 → v12 adiciona `sql_client_connections`; v12 → v13 adiciona `support_ticket` com vínculos `ON DELETE SET NULL` para `note` e `kanban_card`; v13 → v14 aceita chamados `arquivados`; v14 → v15 adiciona a seção Documentos — `doc_file`, `doc_tag`, `doc_tag_link`; v15 → v16 adiciona o vencimento opcional `kanban_card.due`; v16 → v17 adiciona `company.bank_period`, o período de acúmulo do banco de horas). Cada passo é idempotente (`ADD COLUMN/TABLE IF NOT EXISTS`), então re-rodar preserva os dados.
- Tables: `company`, `ponto`, `dia_flag`, `cfg`, `folder`, `note`, `tag`, `note_tag`, `note_file`, `note_revision`, `note_template`, `note_link`, `note_embedding`, `kanban_column`, `kanban_card`, `kanban_block`, `kanban_card_file`, `kanban_activity`, `support_ticket`, `doc_file`, `doc_tag`, `doc_tag_link`, `http_client_collection`, `sql_client_connections`, `object_job`, `day_digest`, `vault_meta`, `vault_item`, `schema_migrations`.
- The vault is **not** partitioned by company: one master password opens every company's records, and `vault_item.company_id` is a tag the server may filter and orphan-check — never a secret. A trigger stops a credential from moving between companies, and deleting a company that still holds credentials is refused (409) until its rows are wiped.
- No column of `vault_meta`/`vault_item` ever holds plaintext: `salt`, `iterations` and `kdf` are public KDF parameters, `check_blob` and `blob` are AES-GCM envelopes (`iv ‖ ciphertext ‖ tag`) produced by the client. Nothing in the backend can open them — there is no key and no password here.
- Partição por empresa via `company_id` + FKs compostas (ex.: `UNIQUE(id, company_id)`), com trigger garantindo que nota e tag sejam da mesma empresa.
- **Mudou o schema?** Incremente `VERSION`, escreva a migração in-place, e lembre que o deploy usa snapshot e migração de cópia (ver `deploy/README.md`).

## Regras de negócio onde elas moram

| Regra | Onde |
|---|---|
| Datas `dd/mm/yyyy`, horas `NN:NN`, decimais `0.75` | `domain/model/common/Parse`, `Str`, `Dur` |
| Feriados Brasil + SP (estado e cidade) | `domain/model/timesheet/Holidays.java` (código, sem internet) |
| Saldo do período de acúmulo, plano diário, tolerância | `domain/model/timesheet/BankRules` + `application/usecase/timesheet/*` (`BankPeriod`, `TimesheetCalculations.computeBank`/`computePeriods`) |
| Avisos de par sobreposto, virada de meia-noite | `application/usecase/timesheet/InspectEntryUseCase` → `NeedConfirm` |
| Relatórios e totais | `domain/model/timesheet/Report` + `adapter/out/export/Csv|Xls|Pdf` |
| Dias de folga por empresa, jornada diária | `company.off`, `company.daily` (parse em `TimesheetRules.offDates`/`parseDailyMins`) |
| Período de acúmulo do banco de horas por empresa | `company.bank_period` (`continuous\|monthly\|bimonthly\|quarterly\|semiannual\|annual`; parse em `BankPeriod.parse`, vazio = contínuo) |

## Anexos (Files + Minio)

- Metadados em `note_file`/`kanban_card_file` (`state`: `uploading → ready | failed`); bytes vão ao MinIO/S3.
- Todo PUT/DELETE passa pela fila `object_job`; o worker de `Files` (`application/usecase/files/*`) processa com retries (`attempts`, `last_error`).
- Sem storage configurado, o resto do app funciona; `/api/health` reporta `storage: disabled|ok|unavailable` e `POST /api/storage/retry` força retry.
- Limite de upload: `PONTO_UPLOAD_MIB` (padrão 20 MiB), refletido no `maxRequestSize` do Javalin.

## Diário + IA (opcional)

- `DiarioRoutes` + `application/usecase/diario/*` geram o resumo do dia (`day_digest`) a partir do ponto, notas e kanban.
- `adapter/out/ai/Assist` fala com Ollama em `127.0.0.1` para sugerir **tags de nota** e **categorias de justificativa**. Sem Ollama: botões não aparecem, nada quebra.
- `adapter/out/ai/Embedder` calcula **embeddings de notas** (`/api/embed`) para a **busca semântica** e grava na tabela `note_embedding`.
  Sem Ollama/modelo ou sem a extensão `vector` no Postgres: a busca cai para a textual, nada quebra.
  Variáveis: `PONTO_OLLAMA_URL` (mesmo Ollama do Assist), `PONTO_EMBED_MODEL` (padrão `nomic-embed-text`).
  Sem a extensão `vector` instalada, os vetores são guardados como texto e a busca semântica faz cosine distance
  em Java — o recurso funciona, só é mais lento. Para uso sério, instale o pgvector:
  `CREATE EXTENSION vector;` (ou veja `docs/backend.md`, seção de busca semântica).

## Base de conhecimento (notas)

As notas têm quatro recursos novos, todos opcionais e sem dependência externa obrigatória:

| Recurso | Onde | Observações |
|---|---|---|
| **Links entre notas** | `[[wikilinks]]` e markdown links `[texto](/notas/{id})` | Gravadas em `note_link` (`kind`: `wikilink` ou `md`). Extraídas a cada save, prunadas quando o link é removido, e resolvidas por título. `GET /api/notes/{id}/links` devolve as notas ligadas; `/backlinks`, as notas que ligam para esta. Links [[título]] ainda sem alvo são ignorados. |
| **Histórico de revisões** | `note_revision` (snapshot completo por save) | Revisões são criadas **antes** de cada update, com limite de 50 por nota. Restaurar recria o estado atual como revisão antes de aplicar o snapshot antigo. `revisions()`, `revision()`, `restoreRevision()`. |
| **Templates** | `note_template` | CRUD por empresa (`GET/POST /api/note-templates`, `PUT/DELETE /{id}`). Aplicar um template substitui título e conteúdo da nota (com confirmação e snapshot). |
| **Busca semântica** | `note_embedding` + `Embedder` | Embeddings calculados no save (`Embedder.embedOne` via `/api/embed`) e consultados por `<=>` (pgvector) ou por cosine distance em Java. Modos de busca: `text` (atual), `semantic` (só vetores), `hybrid` (vetores + texto, padrão no UI). Sem Ollama/`vector`: cai silenciosamente para a busca textual. |

### Codificação no frontend

- **Code fences**: blocos ``` delimitam código; o renderizador (`md.tsx`) aplica um tokenizer
  próprio (`codeTokens.ts` — keywords, strings, comentários, números, tags de HTML) e um botão
  Copiar. Sem dependências novas.
- **Markdown links para notas**: `[texto](/notas/{id})` vira um link na preview (react-router),
  no mesmo padrão dos wikilinks.

### Testes

`test/ponto/domain/model/KnowledgeBaseTest.java` cobre revisões (snapshot, restauração, limite de 50),
templates, extração/pruning de links e degradação da busca semântica.

## Central de alertas (alerts)

`AlertRoutes` + `application/usecase/alerts/*` + `domain/model/alerts/*` agregam, por empresa, os alertas que já existiam espalhados pelo app — sino no cabeçalho (`web/src/ui/AlertsBell.tsx`, polling de 60 s pausado com a aba oculta, snooze de 24 h por empresa em `localStorage`) e cartão no dashboard (5 mais severos):

| Regra (`AlertRules`) | Dispara | Severidade |
|---|---|---|
| `ticket-old` | Chamado aberto há mais de `ticketDays` dias | média |
| `card-overdue` | Cartão kanban com `due` vencido e fora da coluna concluída | alta |
| `card-stuck` | Cartão sem atualização há mais de `cardStuckDays` dias (ignora bloqueados) | baixa |
| `block-open` | Bloqueio aberto há mais de `blockDays` dias | média |
| `balance-negative` | Saldo do mês atual negativo | alta |
| `sync-failed` | Anexo de nota/cartão ou documento em `failed`, ou `uploading` travado há mais de 10 min | alta |
| `doc-pending` | Documento aguardando envio | média |

Os limiares moram na tabela `cfg` (chaves `alerts.ticketDays.<id>`, `alerts.cardStuckDays.<id>`, `alerts.blockDays.<id>` — **sem tabela nova**); `AlertSettings.of` takes inteiros 1–365 e degrada lixo para os padrões 7/14/3. A lista corta em 100 alertas ordenados por severidade. Testes: `AlertsTest`, `ListAlertsInteractorTest`, `AlertRoutesTest`.

## Grafo de conhecimento (graph)

`GraphRoutes` + `application/usecase/graph/GetGraphInteractor` + `domain/model/graph/*` montam o grafo por empresa a partir de consultas existentes (sem cache novo): notas, cartões, chamados, documentos, anexos e tags viram nós (`note`, `card`, `ticket`, `doc`, `note-file`, `card-file`, `tag`, `doc-tag`); wikilinks/links markdown, vínculos de chamado para nota/cartão, anexos e tags viram arestas. `GraphStore` lê tudo numa transação só com folga `limit*2`; `GraphAssembler` deduplica, descarta arestas órfãs e trunca por grau (desempate por key — determinístico). O frontend desenha num canvas próprio com simulação de forças (`web/src/pages/graphLayout.ts` — **sem dependências novas**): pan, zoom, arrastar nó, filtro por nome e `?focus=<key>` para isolar a vizinhança (chega do botão “Ver no grafo” do painel de ligações da nota). Testes: `GraphModelTest`, `GraphRoutesTest`, `web/test/graphLayout.test.ts`.

## Cofre de senha (zero-knowledge)

![Camadas do backend](diagramas/img/backend-camadas.svg)

The vault is the one part of the app where **the server is deliberately dumb**. The browser derives a key
from the master password (PBKDF2-HMAC-SHA256 → AES-256-GCM) and only ever sends sealed blobs. The backend
stores, counts, filters and deletes those blobs without ever being able to read them.

| Piece | File | Job |
|---|---|---|
| Parameters | `domain/model/vault/VaultCrypto.java` | KDF, salt/iv/tag sizes, iteration bounds, the AAD strings, `looksSealed()`, `encode()`/`decode()` |
| Envelope | `iv (12) ‖ ciphertext ‖ authTag (16)`, base64 | The same bytes WebCrypto writes — `test/vault-fixtures.json` and `test/vault-node.mjs` are the contract |
| Records | `domain/model/vault/VaultPayload.java` | The plaintext JSON (`app`, `user`, `pass`, `desc`, `company`) the **client** seals. The backend only checks its shape, never its contents |
| Policy | `application/usecase/vault/*` | A vault must be sealed before records; rekey moves all of it or none of it |
| Storage | `adapter/out/persistence/VaultStore.java` | Opaque blobs, revisions, counters, orphan guards. No cipher, no plaintext model in the imports |
| HTTP | `adapter/in/web/VaultRoutes.java` | Meta, seal, items (single/bulk), rekey, wipe. 423 + `need: "create"` when the cofre does not exist yet |
| Backup file | `adapter/out/export/VaultFile.java` | `ponto-cofre/1`: public header (`format`, `kdf`, `salt`, `iterations`, `count`) + one sealed blob holding the whole list |
| Terminal | `adapter/in/cli/App.java` (`v`) | Unlock, list masked, show one, new/edit/delete, generator (`SecureRandom`), backup, import, rekey, wipe |

**What the server can and cannot do**

| Question | Answer |
|---|---|
| "Which company owns this credential?" | It can — `company_id` is a plaintext tag, used for counting, filtering and orphan checks |
| "Is this a real sealed envelope?" | It can — base64 shape, minimum length, the `looksSealed()` rule |
| "Does this blob decrypt? Is the password right?" | It cannot. There is no key and no password in the process, and there never will be |
| "Did the user seal with a *different* key?" | It cannot tell. Their own client will refuse it (GCM tag mismatch), which is why the unlock test exists |
| "Can I reset the master password?" | No. There is no server-side recovery — losing the password loses the cofre. That is the design, not a gap |

**Invariants**

1. **PBKDF2 is written by hand.** `PBEKeySpec` feeds the JCE a `char[]` and the provider hashes the low 8
   bits of each UTF-16 unit — so `café` would produce a *different* key in Java than in the browser, and every
   real password with accents would break. `VaultCrypto.deriveKey()` hashes UTF-8 bytes, exactly as WebCrypto does.
2. **AAD is *authenticated*, not encrypted.** `updateAAD()`, never `update()` on the context; the AAD binds a
   blob to `ponto:vault:item:<companyId>`, the verifier to `ponto:vault:check`, a backup to its record count.
   Java appends the auth tag to `doFinal()` output, so the envelope is `iv ‖ sealed` — the same bytes the browser
   and the Node mirror produce.
3. **`423 + need: "create"` before a seal exists.** Writing records against a vault with no verifier would leave
   blobs nobody can ever unlock. `VaultSealed` carries `need` and `Web.java` turns it into 423.
4. **Rekey is atomic.** The client decrypts everything, re-seals everything, and submits the full set; one
   transaction replaces every blob plus the verifier. A half-done rekey would open for nobody.
5. **The terminal holds the key only in memory** (`App.cofreKey`), drops it on `lock`, and prints secrets only on
   explicit request (`v s <id>`). Lists show `•••••`.
6. **A backup file is self-verifying.** The outer seal covers the whole list and `count` is the AAD, so a deleted,
   swapped or forged record breaks the tag. A plaintext list is refused *before* any key is derived.

**Terminal keys** (`v`, in the menu): `v` state · `v c` create/open · `v l [text]` list (masked) · `v n` new ·
`v e [id]` edit · `v s [id]` show one secret · `v x [id…]` delete · `v g [n]` generate · `v b [file]` backup ·
`v i [file]` import · `v w` forget this company · `v k` new master password · `v q` lock.
Only `v c` and `v n` may seal an unsealed vault, and both ask for the password twice — so a master password is
never chosen by accident. Everything else refuses an unsealed vault with `v c creates it` instead.

## Variáveis de ambiente

| Variável | Padrão | Efeito |
|---|---|---|
| `PONTO_DB` | `jdbc:postgresql://127.0.0.1:5432/ponto` | JDBC URL (ou `--db=`) |
| `PONTO_PORT` | `8090` | Porta do `--serve` (ou `--port=`) |
| `PONTO_WEB_USER` / `PONTO_WEB_PASSWORD` | — | Login da web (definidos juntos) |
| `PONTO_OPEN_MODE` | — | `1` permite bind sem credenciais (modo aberto); sem ele, bind em `127.0.0.1` |
| `PONTO_HOST` | `0.0.0.0` (aberto) / `127.0.0.1` (sem auth) | Endereço de bind |
| `PONTO_TRUSTED_PROXIES` | loopback | IPs/CIDRs cujos cabeçalhos X-Forwarded-* são honrados |
| `PONTO_DATA_DIR` | `~/.local/share/ponto` | Staging de uploads |
| `PONTO_CSV_SEP` | `;` | Separador do CSV (`,` se preferir) |
| `PONTO_UPLOAD_MIB` | `20` | Limite de upload |
| `PONTO_S3_ENDPOINT/ACCESS/SECRET/BUCKET` | — | MinIO/S3 dos anexos |
| `PONTO_TZ` | `America/Sao_Paulo` | Fuso (compose) |
| `PONTO_USER` | — | Nome padrão do usuário (config salva depois em `cfg.who`) |

## Testes

- `test/` — JUnit (configurado no POM, apesar de fora de `src/test/java`), smoke do terminal (`test/smoke.sh`, `feed.txt`, `feed-cofre.txt`), e `test/Verify.java`/`Normal.java` como fixtures.
- `test/feed-cofre.txt` drives the whole cofre through the real `ponto.Main` (create, two credentials, list, generate,
  backup, re-key, import, delete, lock). `test/smoke.sh` replays it and then greps: the session must show `•••••` and
  never the typed password, and the backup must be `ponto-cofre/1` holding no plaintext.
- The vault is checked against a **third implementation on purpose**: `test/vault-node.mjs` is WebCrypto in Node, the
  stand-in "browser" that both `test/ponto/adapter/out/export/VaultFileTest.java` and the frontend suite must agree with, byte for byte.
  `test/CofreCli.java` runs the real app end to end and asserts the database holds no plaintext for any secret it planted.
- Backend roda no CI (`.github/workflows/`) com PostgreSQL provisionado.
- **Mudou uma regra?** Adicione/ajuste o teste junto — e atualize a doc.

## Glossário rápido

- **registro (entry)** — um par entrada/saída de um dia (`ponto`).
- **falta / dia normal** — flags do dia inteiro (`dia_flag`).
- **saldo** — diferença entre o trabalhado e o plano (`bank`), no período de acúmulo da empresa (`company.bank_period`): contínuo (um saldo único desde o primeiro registro) ou blocos de calendário (mensal, bimestral, trimestral, semestral, anual) que zeram a cada bloco.
- **empresa (company)** — partição dos dados; web exige `companyId`.
- **diário (day_digest)** — resumo do dia (ponto + notas + kanban, com IA opcional).
