# Pesquisa global (Ctrl+K) — notas, chamados, cartões, conexões, requisições HTTP e snippets

## Contexto

O produto tem **seis mundos de dados espalhados em três apps diferentes**, sem nenhuma forma de
achá-los de uma vez:

| Domínio | App de origem | Onde vive |
|---|---|---|
| Notas | web SPA (`/notas`) | Postgres (`note_*`), via `/api` |
| Chamados | web SPA (`/chamados`) | Postgres (`support_ticket`), via `/api` |
| Cartões | web SPA (`/kanban`) | Postgres (`kanban_*`), via `/api` |
| Requisições HTTP | cliente HTTP `ponto-tools` (:1984) | `http_client_collection` (Postgres, por empresa), via `/api/http-client/collection` |
| Conexões SQL | cliente SQL `ponto-tools`/`web-sql` (:1990) | `sql_client_connections` (Postgres, **encriptado**), via `/api/sql-client/connections` |
| Snippets | constantes do cliente SQL (`web-sql`) | código (`SNIPPETS` em `SqlEditorTab.tsx`) — não persistidos |

**Pedido do usuário:** uma única barra de pesquisa (`Ctrl`/`Cmd`+K) que atravessa os seis domínios,
com navegação até a rota/página correta ao selecionar.

**Decisões tomadas com o usuário (planejamento):**
1. **Escopo:** busca unificada *cross-app*, incluindo os 6 domínios.
2. **Navegação ao selecionar:** só os **apps web navegam** (notas → `/notas/:id`, chamados → `/chamados`,
   cartões → `/kanban`). Requisições HTTP, conexões e snippets **não têm rota na web** → ao selecionar,
   mostra *"disponível no cliente local"* (sem navegação).
3. **Conexões:** **busca direta no plaintext**. As conexões já chegam em JSON
   plano via `api.getConnectionsBlob()` (`GET /api/sql-client/connections`);
   o overlay busca pelos campos delas localmente, sem senha e sem descriptografia.
4. **Snippets:** **expor via backend** (endpoint estático), para a web e o cliente SQL compartilharem a lista.

## Arquitetura (decisão central)

A **web SPA é o host** da overlay — é o único app que tem o shell de navegação com rotas reais
(`/notas`, `/chamados`, `/kanban`). A busca é **"híbrida"**: os dados secretos/locais são resolvidos no
browser; o resto vem do backend.

```
              Ctrl/Cmd+K
                  │
          ┌───────────────────┐
          │  SearchOverlay    │  (web/src/ui ou /pages)
          │  - input + results │
          │  - results · conexões │──▶ api.getConnectionsBlob() ──▶ JSON plano do Postgres
          │                   │        (sem criptografia no wire: busca direta)
          └───────┬───────────┘
                  │  query debounce ~150ms
   ┌──────────────┼───────────────┬────────────────────────┐
   ▼              ▼               ▼                        ▼
api.search      api.http     api.snippets        (fetch local
 (notas+chamados  collection   (lista estática)    --fill-- só para
  +cartões)       normalizada)                   preview; navegação
                                                 apenas nos apps web)
```

**Duas chamadas de API não-secretas + uma de blob encriptado:**

- `GET /api/search?q=` → **backend unifica** notas (`/notes/search`), chamados (`/tickets?q=`) e
  cartões kanban (`/kanban`, filtrados por título/corpo). Retorna `results: SearchHit[]` já classificado por
  domínio, cada uma com `{kind, id, title, subtitle, route}`.
- `GET /api/snippets` → lista estática `{label, sql}` (nova, ver abaixo).
- `api.httpClientCollection()` (já existe) → normalizado no browser em `{folder, name, method, url}`.
  (Hoje retorna `Record<string,unknown>` opaco; viável normalizar client-side, mas um endpoint de busca
  normalizado evita mandar JSON gigante. Decisão: normalizar client-side nesta fase — a collection é por
  empresa e geralmente pequena — e reavaliar se ficar lenta.)
- `GET /api/sql-client/connections` (já existe no backend) → devolve o **blob encriptado**; o browser
  descriptografa com a senha informada (mesma derivação de chave + AES-GCM do `web-sql`).

**Navegação ao selecionar (`useNavigate`):**

| kind | ação |
|---|---|
| `note` | `navigate("/notas/" + id)` |
| `ticket` | `navigate("/chamados?ticket=" + id)` — abre o chamado |
| `card` | `navigate("/kanban?card=" + id)` — abre o cartão |
| `http` | sem navegação; mostra *"disponível no cliente HTTP (:1984)"* |
| `connection` | sem navegação; mostra *"disponível no cliente SQL (:1990)"* |
| `snippet` | sem navegação; mostra preview do SQL + *"copiar"* / *"abrir no cliente SQL"* |

## Reuse

- **Overlay/modal e keyboard pattern:** `web/src/ui/Confirm.tsx` — classe `.overlay`, `role="dialog"`,
  focus trap com `Tab`/`Shift+Tab`, `Escape` via `window.addEventListener("keydown")`, `document.body.overflow`.
  Copiar essa estrutura para a overlay de busca (trocar `dialog-actions` por lista de resultados).
- **Trigger de atalho global:** `web/src/pages/useNotesWorkspace.ts:134` — `if ((e.metaKey||e.ctrlKey)&&e.key.toLowerCase()==="s")` + `window.addEventListener("keydown")`. Padrão idêntico para `k`.
- **Busca acento/caso (frontend):** `web/src/pages/noteSearch.ts` — `normalize()` (toLowerCase + NFD) e
  `queryTerms()`/`noteMatchesNormalized()` para matching multitermo case/accent-insensível. Reusar no
  filtro client-side (requests HTTP e conexões descriptografadas).
- **Fatura HTTP única:** `web/src/api.ts` — tudo passa por aqui; só adicionar métodos novos.
  Já existem `api.searchNotes`, `api.tickets`, `api.kanban`, `api.httpClientCollection`, `api.note`.
- **Backend já tem os dados:** `GetHttpClientCollectionQuery`, `GetSqlClientConnectionsQuery` (bootstrap
  `src/main/java/ponto/bootstrap/PontoApplication.java:136-137,407-411`); rotas `/api/http-client/collection`
  e `/api/sql-client/connections` (via `SqlClientRoutes`).
- **Estrutura de resultado:** reutilizar a tecla `kind` já usada em `DiarioTimelineItem.kind`.

## Files to modify

Backend (Java, modo `--serve`):
- `src/main/java/ponto/adapter/in/web/SearchRoutes.java` (**novo**) — rota `GET /api/search?q=` que
  chama os três query existentes (`noteSearch`/`notes`, `tickets`, kanban) e monta `SearchHit[]`.
- `src/main/java/ponto/application/port/in/SearchProvider.java` / interactor (ou um interactor único
  `GlobalSearchInteractor`) que orquestra as três fontes e deforma os hits.
- `src/main/java/ponto/model/SearchHit.java` (**novo**) — DTO puro `{kind,title,subtitle,id,route}`.
- Snippets estáticos: um holder no backend (ex. `ponto.model.Snippets` com a lista fixa `{label,sql}`)
  servido por `GET /api/snippets` (via `SearchRoutes` ou rota própria). **Nota:** drift entre essa lista
  e `SNIPPETS` do `web-sql` deve ser evitado (verificação em teste; regra de docs).

Frontend (React, `web/`):
- `web/src/types.ts` — `SearchHit`, `Snippet`, e status de descriptografia de conexões.
- `web/src/api.ts` — `api.search(q)`, `api.snippets()`, `api.getConnectionsBlob()` (o blob encriptado do
  `/api/sql-client/connections`).
- `web/src/ui/SearchOverlay.tsx` (**novo**) — overlay com input, lista de resultados agrupados por
  domínio, badge/ícone por `kind`, campo de senha para conexões, estado loading/erro/vazio.
- `web/src/ui/useGlobalSearch.ts` (**novo**) — gatilho `Cmd/Ctrl+K`, debounce, fetch, descriptografia de
  conexões (derivação de chave + AES-GCM reutilizada), `useNavigate` ao escolher.
- `web/src/App.tsx` — injetar `<SearchOverlay />` no `Shell` (fora das rotas, sempre presente).
- `web/src/styles.css` — estilos da overlay/resultados (reaproveitar `.overlay`).
- `web/src/pages/noteSearch.ts` — exportar `normalize`/`queryTerms` para reuso no overlay.

Sincronização / docs (regra do projeto — "documentação desatualizada é bug"):
- `docs/frontend.md` — nova rota `/api/search`, `/api/snippets`; nova overlay no diagrama de navegação.
- `docs/backend.md` — nova endpoint `/api/search`, `SearchHit`, lista de snippets.
- Diagramas `docs/diagramas/06-frontend-navegacao.puml` e `09-fluxo-dados-frontend.puml`.

Testes:
- `web/test/` — unitário do overlay (render, filtro client-side, navegação), util de descriptografia de
  conexões (interop com o mesmo vetor do cofre quando aplicável).
- `web/e2e/ponto.spec.ts` — `Ctrl/Cmd+K` abre; busca uma nota e navega; busca um cartão; requisição HTTP
  mostra "disponível no cliente".
- Java — se houver suíte de rotas, testar `/api/search` agregando as três fontes.

## Steps

- [x] Backend: DTO `SearchHit` + interactor `GlobalSearchInteractor` (notas + chamados + cartões); rota `GET /api/search?q=`.
- [x] Backend: holder estático de snippets + rota `GET /api/snippets` (lista `{label,sql}`), mantida em sync com `web-sql` `SNIPPETS`.
- [x] Frontend: `api.search`, `api.snippets`, `api.getConnectionsBlob()` em `api.ts`; tipos em `types.ts`.
- [x] Frontend: exportar `normalize`/`queryTerms` de `noteSearch.ts`.
- [x] Frontend: `SearchOverlay.tsx` (overlay + resultados agrupados + badge por kind + campo de senha).
- [x] Frontend: `useGlobalSearch.ts` — gatilho global `Cmd/Ctrl+K`, debounce, navegação, descriptografia local de conexões.
- [x] Frontend: injerar `<SearchOverlay/>` no `Shell` em `App.tsx`; estilos em `styles.css`.
- [x] Docs: atualizar `docs/frontend.md`, `docs/backend.md` e os dois diagramas PlantUML.
- [x] Testes: unitário web (overlay + navegação + descriptografia), e2e `Ctrl+K`, e (se houver) teste Java do endpoint.

## Verificação

- **Gatilho:** `Ctrl+K`/`Cmd+K` abre a overlay em QUALQUER página; `Escape` fecha; clicar fora fecha.
- **Notas:** digitar termo → aparece a nota; selecionar navega para `/notas/:id` e mostra o conteúdo.
- **Chamados:** digitar título/código → aparece chamado; navega para `/chamados` e o abre.
- **Cartões:** digitar título de cartão → aparece; navega para `/kanban`.
- **Requisições HTTP:** termo encontra request da collection; selecionar mostra *"disponível no cliente HTTP (:1984)"* (sem navegar).
- **Conexões:** a lista sempre presente em JSON plano; busca por nome/alias/localhost etc.;
  selecionar mostra *"disponível no cliente SQL (:1990)"* (sem senha, sem descriptografia).
- **Snippets:** lista siempre presente; mostrar preview do SQL do snippet.
- **Vazio/erro:** query sem resultados → estado "nenhum resultado"; erro de API exibido sem quebrar a overlay.
- **Build/cores:** `npm --prefix web run build` e `mvn package` passam; `npm --prefix web run test` + `./test/smoke.sh`.

## Riscos /.isOpen

- **Conexões no browser (decisão: busca em plaintext):** as conexões já vêm em JSON plano no wire;
  o overlay busca pelos campos sem pedir senha e sem descriptografia. Removida a sensação de
  «senhas no browser» — nenhum campo secreto é coletado para esse grupo.
- **Tempo de sync:** requisições HTTP e conexões só aparecem se o cliente local já sincronizou com o Ponto
  (POST push). Sem sync, o grupo vem vazio — a UI deve indicar "sincronize no cliente local".
- **Drift de snippets:** a lista do backend duplica `SNIPPETS` do `web-sql`. Um teste que compara os dois
  conjuntos evita divergência; a manutenção segue a regra de docs do projeto.
- **Coleção HTTP opaca:** `api.httpClientCollection()` retorna JSON opaco; normalização client-side é a
  escolha desta fase, mas pode crescer. Se a collection ficar grande, migrar a normalização para o backend.
