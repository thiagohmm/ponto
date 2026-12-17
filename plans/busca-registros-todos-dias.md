# Busca por palavras nos registros de ponto (todos os dias + Ctrl+K)

## Context

O usuário precisa pesquisar palavras nas descrições/justificativas dos registros de ponto (ex.: `Gmud` ou `gmud`) e obter **todos os registros correspondentes em todos os dias**, exibindo claramente o dia de cada ocorrência.

**Causa raiz identificada:**
1. Na tela `/registros` (`web/src/pages/useRegistrosData.ts` e `web/src/pages/Registros.tsx`), `de` e `ate` iniciam no mês corrente e não podem ser limpos. Ao buscar por texto, `useRange` permanece `true` e chama `api.entriesRange(de, ate, 500, q)`, restringindo os resultados ao mês selecionado.
2. No backend (`src/main/java/ponto/adapter/out/persistence/Repo.java`), `Repo.search(String q)` usa um único `just ILIKE ?`, sem normalização de acentos nem suporte a múltiplas palavras em qualquer ordem.
3. Na busca global `Ctrl/Cmd+K` (`GlobalSearchInteractor.java` e `SearchOverlay.tsx`), os registros de ponto ainda não fazem parte dos domínios pesquisados.

**Decisões alinhadas com o usuário:**
- **Onde funciona:** tela `/registros` **e** busca global (`Ctrl/Cmd+K`).
- **Filtro de datas em `/registros`:** ao digitar uma palavra na busca, pesquisar automaticamente em **todos os dias** (com opção explícita de restringir ao período `Do mês`/`Até o mês` se desejado).
- **Regras de busca:** insensível a maiúsculas/minúsculas e acentos, com suporte a **múltiplas palavras** em qualquer ordem (todos os termos devem aparecer na justificativa).
- **Exibição em `/registros`:** manter o agrupamento por dia e **destacar visualmente** os termos encontrados na justificativa.

## Approach

### 1. Backend — Busca case/accent-insensitive e multitermo em `ponto`
- Atualizar `Repo.search(String q)` seguindo o mesmo padrão já usado em `NotesStore.list(String q)`:
  - Normalizar a consulta com `Normalizer.Form.NFD` + remoção de diacríticos (`\p{M}`) + `toLowerCase(Locale.ROOT)` e dividir por `\s+` em termos.
  - Se a consulta não produzir termos válidos, retornar `List.of()`.
  - No SQL, normalizar `just` via `translate(lower(coalesce(just, '')), ...)` (incluindo letras acentuadas minúsculas e maiúsculas para independência de locale/collation do PostgreSQL) e aplicar `AND <folded> LIKE ? ESCAPE '\'` para cada termo (escapando `%`, `_` e `\`).
  - Manter a ordenação existente (`ORDER BY dia DESC, coalesce(tin,'99:99') DESC, id DESC`).
- Isso melhora automaticamente `/api/entries?q=...`, `/api/entries?from=...&to=...&q=...`, a busca global e o comando `6` da CLI.

### 2. Backend — Incluir registros de ponto na busca global (`Ctrl+K`)
- Adicionar `ListEntriesQuery` como 5ª dependência de `GlobalSearchInteractor` (e conectar `listEntries` em `PontoApplication.java`).
- Em `GlobalSearchInteractor.search(String query)`, consultar `entries.search(needle)` (limitando a até 25 hits mais recentes para manter o modal responsivo) e mapear cada `Entry` para `SearchHit`:
  - `kind`: `"entry"`
  - `id`: `e.id()`
  - `title`: `Str.d(e.dia()) + " (" + Str.d3(e.dia()) + ") · " + excerpt(e.just())` (garante o **dia do registro** sempre visível ao lado da descrição)
  - `subtitle`: `e.empty() ? "sem horário" : e.stamp() + " · " + e.dur()`
  - `route`: `"/registros?dia=" + Str.iso(e.dia()) + "&entry=" + e.id()`

### 3. Frontend — Tela `/registros` (busca em todos os dias + destaque + deep-link)
- **Helper de destaque puro** (`web/src/pages/noteSearch.ts` ou novo `web/src/highlight.ts`): criar `highlightMatches(text: string, query: string): Array<{ text: string; match: boolean }>` que mapeia índices entre a string original e a forma normalizada (`NFD` sem acentos, minúscula), mescla intervalos sobrepostos de todos os termos da query e devolve segmentos seguros para renderização com `<mark className="search-hl">` (sem `dangerouslySetInnerHTML`).
- **`web/src/pages/useRegistrosData.ts`**:
  - Adicionar estado `restrictPeriod` (default `false`) e `appliedQ` (termo efetivamente carregado para o destaque e banner).
  - Quando `nextQ.trim()` estiver preenchido, `!nextDia` e `!nextRestrictPeriod`, usar `api.entries({ q: nextQ, n: 500 })` (sem `from`/`to`), buscando em **todos os dias** — sem refazer `api.bank` desnecessariamente durante `mode === "filter"`.
  - Aceitar parâmetros iniciais da URL (`dia`, `q`) para que deep-links vindos do `Ctrl+K` já carreguem direto no dia/registro alvo.
  - Adicionar debounce (~250ms) na digitação de `q` (mantendo disparo imediato com `Enter` e botão `Aplicar filtros`, cancelando timers pendentes para evitar requisições duplicadas).
- **`web/src/pages/Registros.tsx`**:
  - Exibir banner claro quando a busca em todos os dias estiver ativa (ex.: `Buscando "gmud" em todos os dias · N registro(s) em M dia(s)`) com ação rápida para alternar `Restringir ao período` / `Buscar em todos os dias`.
  - Se o usuário alterar `Do mês` ou `Até o mês` com `q` preenchido, ativar `restrictPeriod = true` para respeitar a escolha explícita; ao limpar `q` ou clicar em `Limpar filtros`, restaurar `restrictPeriod = false` e o mês corrente.
  - Renderizar a coluna `JUSTIFICATIVA` com `highlightMatches(e.just, appliedQ)` quando houver busca ativa.
  - Ler `loc.search` (`dia`, `entry`, `q`) via `useLocation()`: ao chegar de `/registros?dia=YYYY-MM-DD&entry=ID`, filtrar pelo dia, destacar visualmente a linha do registro (`entry-focus`) e fazer `scrollIntoView({ block: "center" })`.

### 4. Frontend — Busca global (`Ctrl+K`) para registros
- **`web/src/types.ts`**: adicionar `"entry"` em `SearchHitKind`.
- **`web/src/ui/useGlobalSearch.ts`**:
  - Adicionar `"entry"` em `NAVIGABLE_KINDS`, `KIND_LABEL` (`entry: "Registro"`) e na ordem de `groupSearch`.
- **`web/src/ui/SearchOverlay.tsx`**:
  - Corrigir a `key` da lista de `String(hit.id)` para `` `${hit.kind}:${hit.id}` `` (evita colisão de IDs entre registros, notas e chamados).
  - Atualizar placeholder para `"Buscar notas, registros, chamados, cartões, documentos, conexões…"` (preserva o prefixo `"Buscar notas"` esperado pelo teste E2E existente).
- **`web/src/styles.css`**:
  - Adicionar estilos para `.search-badge-entry` (claro e escuro), `mark.search-hl` (destaque dos termos na justificativa, claro e escuro), `.search-scope-bar` (banner de escopo da busca) e `tr.entry-focus` (destaque de linha vinda do `Ctrl+K`).

### 5. Documentação
- Atualizar `docs/backend.md` (busca case/acento/multitermo em `/api/entries?q=` e 5º domínio `entry` em `/api/search?q=`).
- Atualizar `docs/frontend.md` (comportamento de busca em todos os dias em `/registros` e domínio `entry` no `Ctrl+K`).

## Files to modify

**Backend (Java):**
- `src/main/java/ponto/adapter/out/persistence/Repo.java`
- `src/main/java/ponto/application/usecase/GlobalSearchInteractor.java`
- `src/main/java/ponto/bootstrap/PontoApplication.java`

**Frontend (React/TS):**
- `web/src/types.ts`
- `web/src/pages/noteSearch.ts` (ou novo `web/src/highlight.ts` reutilizando `normalize`/`queryTerms`)
- `web/src/pages/useRegistrosData.ts`
- `web/src/pages/Registros.tsx`
- `web/src/ui/useGlobalSearch.ts`
- `web/src/ui/SearchOverlay.tsx`
- `web/src/styles.css`

**Testes:**
- `test/ponto/application/usecase/GlobalSearchInteractorTest.java`
- `test/ponto/adapter/in/web/WebTest.java` (ou novo teste dedicado `test/ponto/domain/model/EntrySearchTest.java` usando `TestDb`)
- `web/test/globalSearch.test.ts`
- `web/test/SearchOverlay.test.tsx`
- `web/test/noteSearch.test.ts` (ou `web/test/highlight.test.ts`)
- `web/test/Registros.test.tsx` (novo: cobre busca em todos os dias, restrição de período, destaque e deep-link)
- `web/e2e/ponto.spec.ts` (fluxo E2E de busca em todos os dias e navegação via `Ctrl+K`)

**Documentação:**
- `docs/backend.md`
- `docs/frontend.md`

## Reuse

- `src/main/java/ponto/adapter/out/persistence/NotesStore.java` (`list(String q)` e `fold(String s)` — referência direta de folding SQL + multitermo em PostgreSQL).
- `src/main/java/ponto/application/usecase/timesheet/ListEntriesInteractor.java` (`entriesList(q, filter, n, skip)` já retorna todas as linhas sem truncar quando `q` está preenchido).
- `src/main/java/ponto/domain/model/Str.java` (`Str.d`, `Str.d3`, `Str.iso`) e `ponto.domain.model.Entry` (`stamp()`, `dur()`, `empty()`).
- `web/src/pages/noteSearch.ts` (`normalize`, `queryTerms`).
- `web/src/api.ts` (`api.entries({ q, dia, n })` e `api.entriesRange(...)` já suportam ambos os modos sem novos endpoints).
- `web/src/pages/Documentos.tsx` (padrão de debounce em busca e consumo de query params de deep-link via `useLocation`).

## Steps

- [x] Atualizar `Repo.search(String q)` para normalização case/acento-insensível, multitermo e escape seguro de `%`/`_`/`\`.
- [x] Integrar `ListEntriesQuery` no `GlobalSearchInteractor` e injetar em `PontoApplication` gerando `SearchHit` com `kind="entry"`, data no título e rota `/registros?dia=<iso>&entry=<id>`.
- [x] Criar utilitário puro `highlightMatches(text, query)` (case/acento-insensível e multitermo) com testes unitários.
- [x] Atualizar `useRegistrosData.ts` e `Registros.tsx` para buscar em todos os dias quando `q` estiver preenchido (com debounce + Enter/Aplicar), banner com toggle de restrição ao período, destaque visual dos termos na justificativa e suporte a deep-link `?dia=&entry=`.
- [x] Atualizar `types.ts`, `useGlobalSearch.ts`, `SearchOverlay.tsx` (incluindo `key={`${hit.kind}:${hit.id}`}` e placeholder) e `styles.css` (`.search-badge-entry`, `mark.search-hl`, `.search-scope-bar`, `tr.entry-focus`).
- [x] Adicionar/atualizar testes Java (`EntrySearchTest`, `GlobalSearchInteractorTest`, `HexagonalArchitectureTest`), Vitest (`highlight`, `globalSearch`, `SearchOverlay`, `Registros`) e Playwright (`web/e2e/ponto.spec.ts`).
- [x] Atualizar `docs/backend.md` e `docs/frontend.md`.

## Verification

1. **Testes unitários frontend:** `npm --prefix web test`
   - `highlightMatches`: maiúsculas/minúsculas (`Gmud`/`gmud`), acentos (`reuniao`/`Reunião`), múltiplos termos, sobreposição, texto sem match.
   - `Registros.test.tsx`: digitar `gmud` chama `api.entries({ q: "gmud", ... })` sem `from`/`to` (todos os dias), destaca `<mark>` no texto, alternar para período chama `api.entriesRange(...)`, limpar filtros volta ao mês corrente, abrir com `?dia=2026-03-10&entry=5` filtra e destaca a linha `#5`.
   - `globalSearch.test.ts` e `SearchOverlay.test.tsx`: agrupamento, label `Registro`, navegação para `/registros?dia=...&entry=...` e ausência de colisão de keys.
2. **Build frontend (obrigatório antes do Maven/E2E):** `npm --prefix web run build`
3. **Testes backend + arquitetura:** `mvn -B verify`
   - `EntrySearchTest` (PostgreSQL real via `TestDb`): busca `gmud`/`Gmud` retornando registros de meses/anos diferentes, acentos (`manutencao` → `Manutenção`), multitermo em qualquer ordem (`gmud banco` → `Banco de dados - GMUD`), isolamento por empresa.
   - `GlobalSearchInteractorTest`: agrega 5 domínios incluindo `entry`, formato do título com dia, limite de hits e rota `/registros?dia=...&entry=...`.
   - `HexagonalArchitectureTest`: confirma conformidade das dependências entre camadas.
4. **Testes E2E:** `npm --prefix web run test:e2e`
   - Registrar entradas em meses distintos com justificativa contendo `Gmud` e `Reunião`, buscar `gmud` em `/registros` validando ambos os dias e `<mark>`, e buscar via `Ctrl+K` navegando para o registro.
