# Busca global: corrigir filtro do kanban + Ctrl+K central de pesquisa

## Context

Dois problemas apontados no fluxo de busca global (Ctrl/Cmd+K):

1. **Bug — cartões do kanban ignoram a consulta.** `GlobalSearchInteractor.search`
   filtra notas e chamados pelo texto digitado, mas adiciona **todos** os cartões
   (`kanban.cards()`), sem filtro. Pesquisar "Kafka" retorna cartões sem relação.
   Além disso, `columnOf()` roda um `stream` sobre `kanban.columns()` para **cada**
   cartão. O teste `GlobalSearchInteractorTest.aggregatesTheThreeDomainsWithTheirClientRoutes`
   consolida o bug: busca "CRM" e espera o cartão "Revisar contrato" (sem
   correspondência) no resultado.

2. **Gap — Documentos não estão na busca.** A seção Documentos (migration v15,
   commit `a71e33a`) é nova e o Ctrl+K não a integra. Requisições HTTP só retornam
   1 hit "umbrella" quando o texto casa com o JSON da coleção inteira.

Objetivo: Ctrl+K vira central de pesquisa de verdade — todos os domínios
pesquisados por texto e com navegação direta.

## Approach

### 1. Backend — corrigir `GlobalSearchInteractor`

- **Filtro do cartão no interactor** (sem mudar a porta `GetKanbanBoardQuery` —
  o board é pequeno, filtro em memória basta): cada termo da consulta (minúsculas,
  sem acentos — espelhando `noteMatches` do frontend, via `java.text.Normalizer`)
  deve aparecer em `title` **ou** `body` do cartão (mesma semântica das notas,
  todos os termos sem acento/case).
- **Colunas uma vez só**: `Map<Integer, String> colById` construído de
  `kanban.columns()` antes do loop; `columnOf` vira lookup no mapa.
- **Integrar Documentos**: novo 4º dependência `ListDocumentsQuery documents` no
  construtor; `documents.list(needle, null)` →
  `SearchHit("document", id, name, ctype, "/documentos?doc=" + id)`.
- Wiring em `PontoApplication` (linha ~312): `listDocuments` já existe
  (linha ~269) — passar no construtor.
- Atualizar Javadoc de `SearchProvider`/`GlobalSearchInteractor` (4 domínios).

### 2. Frontend — kinds novos e navegação

- `web/src/types.ts`: `SearchHitKind` += `"document"`.
- `web/src/ui/useGlobalSearch.ts`:
  - `KIND_LABEL.document = "Documento"`; `NAVIGABLE_KINDS` += `document`;
  - `groupSearch`: ordem `["note","ticket","card","document","connection","http","snippet"]`.
- `web/src/styles.css`: badges `.search-badge-document` (+ tema escuro).
- `web/src/pages/Documentos.tsx`: **deep link** `?doc=<id>` abre a preview —
  mesmo padrão do kanban (`useLocation` + `URLSearchParams` + ref `seen`,
  ver `Kanban.tsx:42-53`).

### 3. Frontend — HTTP por requisição

- `buildHttpHits`: iterar `collection.items[]` (shape `{id, name, method, url, …}`
  — ver `CollectionStore.empty()`/`http-ui/app.js`) e produzir 1 hit por request
  (haystack `name + method + url`, via `noteMatches`), em vez de 1 hit da coleção
  inteira. Seguem **não navegáveis** (hint "disponível no cliente local" — o
  editor é o `ponto-tools`, não há rota web).

### 4. Testes errados → corrigidos

- `test/ponto/application/usecase/GlobalSearchInteractorTest.java`:
  - cartão com título correspondente ("Revisar contrato **CRM**") volta no hit;
    cartão sem correspondência **não** volta;
  - mock do `GetKanbanBoardQuery` conta chamadas de `columns()` → assert de 1x;
  - teste novo: documento volta como hit `document` com rota `/documentos?doc=<id>`.
- `web/test/globalSearch.test.ts`: ajustar `buildHttpHits` (hits por request),
  kinds novos em `groupSearch`/`NAVIGABLE_KINDS`/`KIND_LABEL`.

### 5. Docs (regra do repo: doc desatualizada é bug)

- `docs/backend.md`: linha de `GET /api/search` + parágrafo "Pesquisa global" —
  agora 4 domínios, filtro do cartão por texto, rota `/documentos?doc=<id>`.
- `docs/frontend.md`: seção "Pesquisa global" — tabela de fontes (Documentos
  integrada via backend; HTTP por requisição), ordem dos grupos.

## Files to modify

- `src/main/java/ponto/application/usecase/GlobalSearchInteractor.java` (filtro, mapa de colunas, docs)
- `src/main/java/ponto/application/port/in/SearchProvider.java` (javadoc)
- `src/main/java/ponto/bootstrap/PontoApplication.java` (wiring 4º dependência)
- `test/ponto/application/usecase/GlobalSearchInteractorTest.java` (testes corrigidos)
- `web/src/types.ts` (`SearchHitKind`)
- `web/src/ui/useGlobalSearch.ts` (labels, navegáveis, ordem, `buildHttpHits` por request)
- `web/src/styles.css` (badge `document`)
- `web/src/pages/Documentos.tsx` (deep link `?doc=`)
- `web/test/globalSearch.test.ts` (+ possivelmente `web/test/Documentos.test.tsx` p/ deep link)
- `docs/backend.md`, `docs/frontend.md`

## Reuse

- `ListDocumentsQuery.list(q, tagId)` + `ListDocumentsInteractor` (já cabidos no `PontoApplication`) — `src/main/java/ponto/application/port/in/documents/`, `usecase/documents/`
- `noteMatches`/`normalize` (`web/src/pages/noteSearch.ts`) para o matching local do frontend
- Padrão de deep link de `web/src/pages/Kanban.tsx` (lines 42–53, `useLocation` + `seenCard` ref)
- `SearchHit` (`src/main/java/ponto/domain/model/SearchHit.java`) — sem mudança de shape
- `KIND_LABEL`/`groupSearch`/`NAVIGABLE_KINDS` existentes em `useGlobalSearch.ts`

## Steps

- [x] `GlobalSearchInteractor`: filtro de cartão por termos (title/body) + mapa `colById` (1 carga)
- [x] `GlobalSearchInteractor`: 4º dependência `ListDocumentsQuery` → hits `document`
- [x] `PontoApplication`: passar `listDocuments` no construtor
- [x] `GlobalSearchInteractorTest`: corrigir teste do cartão (match/no-match), assert 1 chamada de `columns()`, teste de documento
- [x] `types.ts` + `useGlobalSearch.ts`: kind `document`, labels, ordem, navegável
- [x] `styles.css`: badge `document` claro/escuro
- [x] `Documentos.tsx`: deep link `?doc=<id>` abre preview
- [x] `buildHttpHits`: 1 hit por request (`items[]`)
- [x] `web/test/globalSearch.test.ts` (+ `Documentos.test.tsx` se possível)
- [x] `docs/backend.md` + `docs/frontend.md`

## Verification

- `mvn -o verify` (inclusive `GlobalSearchInteractorTest` corrigido)
- `npm --prefix web ci && npm --prefix web test && npm --prefix web run build`
- Manual (`./ponto --serve`):
  - Ctrl+K "Kafka" → nenhum cartão sem relação; cartão "Kafka consumer" aparece com nome da coluna
  - Ctrl+K com nome de um documento → hit "Documento" → seleção abre `/documentos` com a preview do arquivo
  - Ctrl+K com URL de uma requisição → hit por request específica (hint local)
  - Carregar `/documentos?doc=3` diretamente → preview abre
- `./test/smoke.sh` (regressão geral)
