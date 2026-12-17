# Reorganização do backend Java (mantendo a arquitetura hexagonal)

> Rascunho revisado com o usuário. Nenhuma mudança de código ainda — este é o plano.

## Contexto

O backend já é hexagonal (`domain` / `application` / `adapter` / `bootstrap`) e tem uma fitness function
(`HexagonalArchitectureTest`) que valida as fronteiras. Porém a organização interna sofre com:

- `domain/model` com **57 arquivos soltos em um único pacote** (records de domínio, regras puras como
  `BankRules`/`TimesheetRules`/`Holidays`/`Parse`/`VaultCrypto` e helpers como `Str`/`Dur`/`Time`/`Cols`
  misturados);
- `application/port/in/CompanyScope` com **~80 getters em 141 linhas** e `bootstrap/PontoApplication` com
  **~90 campos e getters em 524 linhas** (god class de composição);
- `adapter/in/web/Web.java` com **611 linhas** (shell + middleware + ~30 rotas inline);
- `test/` fora de `src/test/java` (decisão deliberada do POM — fora do escopo).

**Objetivo:** reorganizar a estrutura interna **sem mudar a arquitetura** (Hexagonal + CQRS intactos,
sem mudar endpoints, contratos JSON, schema ou env vars), com o fitness test e a documentação atualizados.

## Decisões (confirmadas com o usuário)

- Escopo: **domain/model por subdomínio** + **CompanyScope + PontoApplication** + **Web.java em route classes**.
- Execução: tudo de uma vez, verificado por etapa.
- Escopo: organização **+ limpeza** de código morto/duplicado óbvia.
- Docs e fitness test acompanham.

## Abordagem

### 1. `domain/model` → subpacotes por subdomínio

**Shared primitives (ficam em `ponto.domain.model.common`)** — usados por ≥3 subdomínios:

| Arquivo | Papel |
|---|---|
| `Str` | formatação (datas, horas, decimais) |
| `Dur` | formatação de duração |
| `Time` | relógio único (CLI/web/parsers) |
| `Parse` | parsing pt-BR (data/hora/número) |
| `Cols` | colunas das tabelas de entrada |
| `CacheDomain` | partição lógica de cache (invalidação) |
| `Snippets` | templates SQL compartilhados (web + sql-client) |

**`domain/model/timesheet/`** (20 arquivos): `BankDay`, `BankRules`, `BankSnapshot`, `BankSummary`,
`DayClassification`, `DayFlags`, `EntriesPage`, `Entry`, `EntryTotals`, `EntryWarn`, `FilteredRange`,
`Holidays`, `HomeView`, `JustCategory`, `JustSuggestion`, `MonthSaldo`, `Period`, `Report`,
`TimesheetRules`, `TimesheetStats`.

**`domain/model/notes/`** (9): `Folder`, `Note`, `NoteFile`, `NoteLink`, `NoteRevision`,
`NoteSearchHit`, `NoteTemplate`, `Tag`, `TagRef`.

**`domain/model/kanban/`** (5): `KanbanBlock`, `KanbanBlockKind`, `KanbanCard`, `KanbanCardFile`, `KanbanColumn`.

**`domain/model/documents/`** (2): `DocFile`, `DocTag`.

**`domain/model/vault/`** (7): `VaultCrypto`, `VaultDraft`, `VaultGen`, `VaultItem`, `VaultMeta`,
`VaultPayload`, `VaultRewrap`.

**`domain/model/tickets/`** (3): `SupportTicket`, `SupportTicketRules`, `SupportTicketStatus`.

**`domain/model/company/`** (2): `Company`, `ConfigView`.

**`domain/model/diario/`** (3): `DayDigest`, `DaySummary`, `DigestView`.

**`domain/model/search/`** (1): `SearchHit`.

Notas de dependência: `Cols` importa `Entry` + `Str` → vai pra `common` com import explícito de
`timesheet.Entry` e `common.Str` (não cria ciclo — `Entry` não importa `Cols`).
`DayClassification` importa `Holidays` (mesmo subpacote). `Report` importa `Entry`/`Period`/`Str`/`Dur`
→ import explícito dos subpacotes. `BankSnapshot` importa `BankSummary`/`BankDay`/`MonthSaldo`.

**Reescritas de imports** (mecânicas, ~250 arquivos): os `import ponto.domain.model.X;` viram
`import ponto.domain.model.<subpacote>.X;`. Os **42 arquivos com wildcard** `import ponto.domain.model.*;`
precisam virar imports explícitos de cada classe usada (ex.: `import ponto.domain.model.timesheet.Entry;`).
Os **356 imports explícitos** viram `<subpacote>.X`. Recomenda-se fazer a substituição com script +
`mvn compile` a cada passo, verificando que zero referências restaram em `ponto.domain.model.<nome>`.

### 2. `CompanyScope` → interfaces por subdomínio + `PontoApplication` por wiring

**`CompanyScope`** deixa de declarar ~80 getters soltos e passa a estender uma interface por subdomínio
(todas em `ponto.application.port.in.<subdomínio>`):

```java
public interface CompanyScope extends
        TimesheetScope, CompanyRegistryScope, NotesScope, KanbanScope, FilesScope,
        DocumentsScope, DiarioScope, VaultScope, AssistScope, ConfigScope,
        HttpClientScope, SqlClientScope, TicketsScope, SearchScope, ExportScope {
    int companyId();
    LocalDate today();
    CompanyScope forCompany(int id);
    void startBackgroundWorkers();
    void closeResources();
}
```

Cada subinterface declara só os getters do seu contexto (ex.: `TimesheetScope` declara
`registerEntry()`, `listEntries()`, `getHome()`…). **Nenhum call site muda** — `svc.listEntries()` continua
funcionando, agora herdado de `TimesheetScope`.

**`PontoApplication`** (524 linhas → ~170): vira um Composition Root fino que:

- mantém os campos compartilhados (`Db`, `companyCache`, `cache`, `scopedApps`, `LazyAttachments`,
  `assist`, `embedder`, `reportExporter`, `vaultBackup`, `calendar`, `cachedOffRaw/OffSet`);
- delega a construção de cada contexto a um **wiring por subdomínio** em `bootstrap/` (classes
  package-private, uma por contexto):
  `TimesheetWiring`, `CompanyWiring`, `NotesWiring`, `KanbanWiring`, `FilesWiring`, `DocumentsWiring`,
  `DiarioWiring`, `VaultWiring`, `AssistWiring`, `ConfigWiring`, `HttpClientWiring`, `SqlClientWiring`,
  `TicketsWiring`, `SearchWiring`;
- os ~80 getters viram delegações de uma linha (`return timesheet.listEntries();`);
- `LazyAttachments` continua como inner class (precisa do `lock` compartilhado).

Cada wiring tem: construtor com os objetos compartilhados necessários + os campos do contexto + getters
package-private. Isso mantém a lógica de wiring legível e testável sem mexer na ordem de construção
(ex.: `getDailySnapshot` depende de `getBankSnapshot::dailyMinutes` e `getDayDetails`).

### 3. `Web.java` → route classes por contexto

O padrão já usado (`NoteRoutes`, `DocumentRoutes`, `KanbanRoutes`…) é: classe package-private final,
construtor `(Function<Context, CompanyScope> scope)`, `register(Javalin)`. `Web.java` fica como shell:
CSP, static assets, gzip, auth middleware, exception handlers, health/login/me/logout, `bindPolicy`,
`start()`, e as delegações `service(ctx)`.

Extrações (novas classes em `adapter/in/web/`):

- `TimesheetRoutes` — `/api/home`, `/api/entries*`, `/api/days*`, `/api/day`, `/api/holiday`,
  `/api/bank`, `/api/sum`, `/api/export/{kind}` — e os records `EntryReq`, `FaltaReq`, `FlagReq`.
- `CompanyRoutes` — `/api/companies*` (GET/POST/PUT/DELETE + `/active`) — e `CompanyReq`.
- `ConfigRoutes` — `/api/config` (GET/PUT) + `/api/just-categories` — e `ConfigReq`.

Ficam no shell: `/api/health`, `/api/login`, `/api/me`, `/api/logout`, `/api/storage/retry`,
`/api/search`, e as route classes existentes (notes, documents, kanban, assist, diario, vault,
httpclient, sqlclient, tickets, search).

`Web.java` cai de 611 para ~280 linhas.

### 4. Limpeza (escopo "organização + limpeza")

- Remover/deduplicar código morto encontrado durante a leitura (ex.: getters/fields redundantes em
  `PontoApplication`, imports não usados).
- Manter contratos JSON idênticos (a tabela de "chaves de contrato" em `Json.java` **não muda**).

### 5. Testes e docs acompanham

- `test/ponto/architecture/HexagonalArchitectureTest.java`: valida por subpacote (continua scaner
  recursivo — sem mudança obrigatória, mas conferir que os imports de `domain.model.<sub>` não quebram).
- Atualizar `docs/arquitetura.md` (mapa de pacotes) e `docs/backend.md` (tabela de camadas + referências
  a `model/<arquivo>` → `model/<sub>/<arquivo>`).
- Revisar `test/ponto/domain/model/*` — os testes continuam funcionando (imports reescritos).

## Arquivos a modificar

- `src/main/java/ponto/domain/model/**/*.java` (57 arquivos movidos para subpacotes)
- `src/main/java/ponto/application/port/in/*.java` (CompanyScope + novas subinterfaces)
- `src/main/java/ponto/bootstrap/PontoApplication.java` (+ ~14 wirings novos)
- `src/main/java/ponto/adapter/in/web/Web.java` (+ ~3 route classes novas)
- `src/test/**/*.java` e `test/**/*.java` (imports reescritos)
- `docs/arquitetura.md`, `docs/backend.md`

## Verificação

- `mvn test` — fitness test de arquitetura + JUnit (test/ fora de src/test/java, configurado no POM).
- `mvn -o package` — build + jar gordo (`target/ponto.jar`).
- Smoke CLI (`test/smoke.sh`) — se aplicável e se o banco/ambiente permitir.

## Ordem de execução (por etapa, cada uma verificada)

1. `domain/model` → subpacotes + imports (compilar, rodar testes).
2. `CompanyScope` + `PontoApplication` → wirings (compilar, rodar testes).
3. `Web.java` → route classes (compilar, rodar testes).
4. Limpeza + docs.
5. Verificação final: `mvn test` + `mvn -o package`.

## Status (2026-12-17)

- [x] Etapa 1 — `domain/model` → subpacotes por subdomínio (compila, 155 testes verdes)
- [x] Etapa 2 — `CompanyScope` → subinterfaces + `PontoApplication` → wirings por contexto (compila, 155 verdes)
- [x] Etapa 3 — `Web.java` → route classes (`TimesheetRoutes`, `CompanyRoutes`, `ConfigRoutes`) (compila, 155 verdes)
- [x] Etapa 4 — Limpeza (`nz`/`isBlank` deduplicados em `TextUtil`, imports auto-import removidos) + docs (`arquitetura.md`, `backend.md`, `README.md`, `deploy/README.md`, `diagramas/*.puml`)
- [ ] Etapa 5 — Verificação final: `mvn test` + `mvn -o package`

Notas:
- `SearchScope` foi criado em `application/port/in` (subinterface) junto com o resto; `SearchWiring` em bootstrap.
- `TextUtil` (package-private, `adapter/in/web`) centraliza `nz`/`isBlank` antes duplicados em 7 route classes.
- Os `.puml` dos diagramas foram atualizados; os `.svg` em `docs/diagramas/img/` ainda mostram a árvore antiga (PlantUML não disponível neste ambiente para regenerar).
- Referências históricas em `analise-arquitetural-*.md`, `PLAN-melhorias.md`, `plans/global-search.md` e `.kilo/plans/` foram deixadas como registro histórico.
