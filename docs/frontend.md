# Frontend (React 19 + Vite + TypeScript)

> ⚠️ **REGRA**: mudou uma página, uma rota, um endpoint chamado ou um tipo? Atualize este arquivo e os diagramas [06-frontend-navegacao](diagramas/06-frontend-navegacao.puml) e [09-fluxo-dados-frontend](diagramas/09-fluxo-dados-frontend.puml) **no mesmo PR**.

## Como rodar

```sh
npm --prefix web ci          # instalar dependências
npm --prefix web run dev     # dev server do Vite
npm --prefix web run test    # Vitest + Testing Library
npm --prefix web run test:e2e# Playwright (Chromium)
npm --prefix web run build   # tsc -b && vite build → web/dist (Maven embute no JAR)
```

O build de produção vai para `web/dist` e o Maven o embute no JAR — o Javalin serve a casca em `/` e os assets com hash em `/assets` (cache imutável).

## Visão geral

![Navegação do frontend](diagramas/img/frontend-navegacao.svg)

```
web/src/
├── main.tsx / App.tsx   # rotas, providers, shell
├── api.ts               # ÚNICO cliente HTTP
├── types.ts             # tipos espelhados dos DTOs Java + ApiError
├── Auth.tsx             # LoginPage, AuthProvider, RequireAuth
├── Company.tsx          # CompanyProvider + CompanyBar (empresa por aba)
├── mask.ts / md.tsx     # máscara de hora NN:NN e markdown
├── justTaxonomy.ts      # categorias de justificativa
├── useAssist.ts         # sugestões IA (opcional, Ollama)
├── vault/              # Cofre: crypto.ts (WebCrypto), model, generator, strength,
│                     #   duplicates, clipboard, session (auto-lock), settings,
│                     #   file.ts (ponto-cofre/1 backup), Vault.tsx (workspace hook)
├── pages/              # 1 aba = 1 chunk lazy
└── ui/                  # Confirm, Unsaved, Connection, Bars, BrandMark
```

### Princípios que guiam o código

1. **Uma aba = um arquivo** (`App.tsx`): carregamento inicial baixa só a casca + a tela aberta; as demais entram como chunks `lazy`.
2. **Todo HTTP passa por `api.ts`**: páginas nunca chamam `fetch` direto.
3. **Toda URL de API leva `companyId`**: `companyUrl()` acrescenta o parâmetro; sem empresa selecionada, ele lança erro amigável.
4. **Providers na ordem certa** (`App.tsx` → `Shell`): `ConfirmProvider > UnsavedProvider > Connection > CompanyProvider > páginas`.
5. **The cofre keeps its key in memory only**: `vault/Vault.tsx` holds the derived `CryptoKey` while the page is open
   and drops it on lock, on navigation and on unmount. The master password and the key never touch `localStorage` or
   `sessionStorage`; only the idle-lock *minutes* are stored (`ponto-cofre-settings`).

## Rotas

| Rota | Página | O que faz |
|---|---|---|
| `/login` | `LoginPage` (`Auth.tsx`) | Login (cookie `ponto_session`) |
| `/` | `pages/Home.tsx` | Dashboard unificado: KPIs (horas, saldo, pendências, bloqueios, previsão de fechamento, hoje), gráficos (saldo acumulado, horas/semana, tarefas por coluna, bloqueios por tipo), tarefas pendentes, bloqueios ativos e atividades recentes (`pages/Dashboard.tsx` + `pages/useDashboard.ts`); depois a lista de registros com filtros e gráficos de dia/banco |
| `/registros` | `pages/Registros.tsx` + `pages/useRegistrosData.ts` | Tabela principal de registros: batida rápida, filtros (texto, dia, período, duração, faltas/normais), busca de justificativa em **todos os dias** e deep-link do Ctrl+K (`?dia=&entry=&q=`) |
| `/novo` e `/edit/:id` | `pages/Form.tsx` | Formulário com máscara `NN:NN` e "Salvar e lançar outra" |
| `/soma` | `pages/Sum.tsx` | Totais por dia, banco de horas, gráfico de 12 meses |
| `/diario` | `pages/Diario.tsx` | Tudo do dia: ponto + notas + kanban + resumo IA |
| `/notas(/:id)` | `pages/Notes.tsx` | Notas com pastas, tags e anexos |
| `/kanban` | `pages/Kanban.tsx` | Colunas e cartões arrastáveis, vencimento opcional (`due`), bloqueios (inclui tipo "Chamado", que cria/vincula um chamado ao cartão), anexos |
| `/chamados` | `pages/Tickets.tsx` | Links de chamados de suporte por empresa (código, status, sistema, data de abertura, observações e vínculos opcionais com Notas e Kanban) |
| `/grafo` | `pages/Grafo.tsx` + `pages/graphLayout.ts` | Grafo de conhecimento em canvas próprio: simulação de forças sem dependências, filtro por kind/nome, pan, zoom, arrastar nó e foco `?focus=<key>` |
| `/exportar` | `pages/Export.tsx` | PDF/XLS/CSV por período (`exportUrl`) |
| `/config` | `pages/Config.tsx` | Nome, dias de folga, jornada, empresas, storage e limiares da central de alertas |
| `/cofre` | `pages/Cofre.tsx` | Password vault: unlock with the master password, one company filter over all companies, generator, copy, auto-lock, sealed backup export/import, rekey |

As `Routes` são remontadas com `key={companyId}` — trocar a empresa remonta as páginas (sem estado velho de outra empresa).

O cabeçalho (`workspace-header`) traz, à direita, o **sino de alertas** (`ui/AlertsBell.tsx`: polling de 60 s pausado com `document.hidden`, snooze de 24 h por empresa em `localStorage`, agrupa por tipo e leva à rota de cada alerta) e o seletor de empresa (`CompanyBar`). O dashboard (`pages/Dashboard.tsx` + `useDashboard.ts`) mostra os 5 alertas mais severos com link para `/config`.

## Pesquisa global (Ctrl/Cmd+K)

Uma única overlay (`ui/SearchOverlay.tsx`) atravessa os oito mundos de dados de uma vez. Ela é colocada sempre presente no `Shell` (fora das rotas) e aberta por `Cmd`/`Ctrl`+K em qualquer página; fechada por `Esc` (ou clicando fora). A busca é **híbrida**: os dados secretos/locais são resolvidos no browser, o resto vem do backend.

| Fonte | chamada `api.ts` | Onde vive | Ao selecionar |
|---|---|---|---|
| Notas, chamados, cartões, documentos, registros | `api.search(q)` → `{hits: SearchHit[]}` | backend `/api/search` (agrega notas + chamados + kanban + documentos + registros de ponto) | navega: `/notas/:id`, `/chamados?ticket=<id>`, `/kanban?card=<id>`, `/documentos?doc=<id>` (abre a preview do arquivo), `/registros?dia=<iso>&entry=<id>` (filtra o dia e destaca a linha) |
| Conexões SQL | `api.getConnectionsBlob()` → blob | `/api/sql-client/connections` | “disponível no cliente local” — busca no plaintext do blob, sem senha nem descriptografia |
| Requisições HTTP | `api.httpClientCollection()` | `/api/http-client/collection` | **um hit por requisição** (`items[]`: nome/método/URL casam localmente) → “disponível no cliente local” |
| Snippets | `api.snippets()` → `{snippets}` | backend estático `/api/snippets` | preview do SQL + “disponível no cliente local” |

Fluxo (`ui/useGlobalSearch.ts`):
1. Digita → `debounce` ~150ms → `api.search(q)` (**server hits**) **e** em paralelo `api.getConnectionsBlob()`, `api.snippets()`, `api.httpClientCollection()` (recursos locais); a primeira query também pré-carrega essas fontes.
2. O overlay agrupa por domínio (`groupSearch`, badge por `kind`; ordem: nota, chamado, cartão, **documento**, **registro**, conexão, HTTP, snippet) e filtra client-side as conexões, HTTP (por requisição) e snippets via `noteMatches` (`connectionHaystack` / `snippetHaystack` / `buildHttpHits`).
3. Ao abrir: `useNavigate` navega **só** para `note`/`ticket`/`card`/`document`/`entry` (`NAVIGABLE_KINDS`); os domínios locais mostram “disponível no cliente local” sem navegação.

Notas:
- **Conexões no plaintext**: `api.getConnectionsBlob()` já devolve o JSON das conexões (sem a senha); o overlay busca pelos campos delas localmente — não há descriptografia no wire.
- `useGlobalSearch.ts` exporta `connectionHaystack`, `snippetHaystack`, `buildConnectionHits`, `buildSnippetHits`, `buildHttpHits`, `groupSearch`, `NAVIGABLE_KINDS` e `KIND_LABEL`.
- Os endpoints `/api/search` e `/api/snippets` também estão listados em [backend.md](backend.md) — atualize os dois lados juntos.
- A lista de snippets é duplicada em `web-sql`; o teste Java `SnippetsDriftTest` compara as duas e falha se divergirem.

## Busca de justificativas (`/registros`)

A caixa "Buscar justificativa" pesquisa **todos os dias** quando há texto (sem intervalo de mês): chama
`api.entries({ q, n: 500 })` e mostra o banner “Buscando “q” em todos os dias · N registro(s) em M dia(s)”.
As regras de matching são as do backend: case/acento-insensitive e multitermo (todos os termos, qualquer
ordem). Os termos encontrados ganham destaque na coluna JUSTIFICATIVA via `highlightMatches`
(`pages/noteSearch.ts` → `<mark className="search-hl">`, sem `dangerouslySetInnerHTML`).

- **Debounce** ~250 ms ao digitar; `Enter` e `Aplicar filtros` disparam na hora.
- **"Restringir ao período"** (banner ou ao mexer nos meses `Do mês`/`Até o mês`) troca para
  `api.entriesRange(from, to, …)`; "Buscar em todos os dias" volta ao modo global (`restrictPeriod` default `false`).
- **Deep-link** `/registros?dia=<iso>&entry=<id>&q=<termo>` (vindo do Ctrl+K): filtra o dia, destaca a linha
  (`entry-focus` + `scrollIntoView`) e a URL é re-lida mesmo com a página já montada (`useLocation`).
- Testes: `web/test/Registros.test.tsx` (Vitest) e `test/ponto/application/usecase/EntrySearchTest.java`
  (PostgreSQL real via `TestDb`).

## Fluxo de dados

![Fluxo de dados](diagramas/img/fluxo-dados-frontend.svg)

1. Página/hook chama `api.algumaCoisa()`.
2. `api.ts` monta a URL com `companyId`, `credentials: "include"` (cookie) e `Content-Type: application/json`.
3. Em caso de erro:
   - **401** → `goLogin()` redireciona para `/login?next=<rota atual>`;
   - **409 com `need`** (`midnight`/`overlap`) → `ApiError(status, need)`; o componente pergunta no `ConfirmProvider` e **reenvia com a flag de confirmação** (`confirmMidnight`/`confirmOverlap`);
   - 500 → mensagem com `requestId` para reportar.
4. Resposta validada por tipos de `types.ts` (espelho manual dos DTOs Java — **atualize os dois lados juntos**).

### Empresa ativa por aba

- `CompanyProvider` guarda a empresa em `sessionStorage` — cada aba do navegador lembra a própria escolha.
- O seletor fica no cabeçalho (`CompanyBar`).
- Isso não muda a preferência do terminal (`cfg.company`).

## PWA e offline

- `web/public/sw.js` (registrado **só em produção**, stampado com a versão do build por `tools/stamp-sw.mjs`) cacheia a casca e `/assets/` para instalar como app.
- O SW **não** intercepta `GET /api/*`: um fallback JSON 503 quebrava listagem/download de anexos no HTTPS (PiTunnel); a UI de conexão já cobre offline.
- `manifest.webmanifest` + ícones (`icon-192/512`, apple-touch).
- Service worker exige contexto seguro: HTTPS ou `localhost`; HTTP simples de LAN serve a interface sem instalar.
- **Cofre** também exige contexto seguro: em HTTP da LAN o browser não expõe `crypto.subtle` e a tela avisa para abrir via HTTPS (túnel) ou localhost — a mensagem antiga que culpava o browser era falsa.
- Sem rede a casca abre, mas os dados pedem conexão — o `ui/Connection` avisa.

## Páginas de ferramentas locais (HTTP & SQL)

As abas **HTTP** e **SQL** (`/http`, `/sql`) são páginas de divulgação do JAR local `ponto-tools.jar`, compartilhando a mesma casca visual: `pages/ToolPage.tsx` é um componente genérico (herói com ícone, grade de recursos, passos numerados, caminhos e flags) parametrizado pelo conteúdo de cada ferramenta. Mesmas cores do app (`var(--accent)`, `--card`, `--line`, `--muted`) e mesmo formato de dados (`ponto-tools.jar`, porta local, flags) — só as features, passos e caminhos mudam.

### Design unificado dos clientes locais (ponto-http / ponto-sql)

Os dois clientes locais embutidos no JAR (`ponto-tools/src/main/resources/http-ui/` e `web-sql/`) seguem a mesma identidade visual do Ponto:

- **Mesma marca**: relógio Ponto (SVG inline) na sidebar do HTTP e no header do SQL.
- **Mesma paleta**: fundo `#f5f5f7`, cards brancos, bordas `#e5e5ea`/`#d2d2d7`, acento `#007aff`, texto `#1d1d1f`, muted `#6e6e73`, code `#1d1d1f` (`#e8e8ed`).
- **Mesmas medidas**: cantos 8–12px, scrollbars suaves, focus ring `rgba(0,122,255,.22)`.
- HTTP: sidebar collection (Bruno-like) com header branco; SQL: header branco com badges neutros e workspace 3 painéis (tree/tabs/editor).

### Sincronização de conexões (ponto-http / ponto-sql)

Os dois clientes locais sincronizam com o banco Ponto (https://ponto-thiagohmm1.us1.pitunnel.net):

- **ponto-http**: coleção HTTP sincronizada via `GET/PUT /api/http-client/collection` com `RemoteSync` (porta `RemoteSyncPort`), polling 2s + auto-push 250ms debounce.
- **ponto-sql**: conexões SQL sincronizadas via `GET/PUT /api/sql-client/connections` com `SqlRemoteSync` (mesma arquitetura), polling 2s + auto-push 250ms debounce.

**Segurança dos secrets**:
- HTTP: secrets (auth tokens) ficam em localStorage, não sincronizados.
- SQL: secrets (password, sslKeyPassword, sslTrustPassword, sshPassword, sshPrivateKey, sshPassphrase) são criptografados com **AES-256-GCM** antes de enviar ao servidor. A chave é derivada da senha do Ponto via **HMAC-SHA256** (`SecretCrypto.deriveKey`). O blob armazenado no servidor é um JSON com os campos `*Enc` (hex), desvinculado das senhas em texto puro.
- No pull, o cliente descriptografa os secrets localmente e os armazena no keychain do sistema (ou arquivo `passwords.json` com permissão 600).

**Arquitetura**:
- Ponto servidor: tabela `sql_client_connections` (1 blob por empresa, com `revision`), `SqlClientStore`, `SqlClientRoutes`, use cases `GetSqlClientConnections`/`SaveSqlClientConnections`.
- ponto-tools: `SqlRemoteSync` (HTTP client), `SecretCrypto` (AES-256-GCM), `SqlRemoteSyncInteractor`, `/api/remote*` routes, `SyncDialog.tsx` (React).

## UX que vale saber

- **Máscara de hora** (`mask.ts`): só dígitos; digitar `830` vira `08:30`; botão **agora** preenche o relógio.
- **Salvar e lançar outra** (`Form.tsx`): mantém o dia em tela para registrar vários pares sem reabrir.
- **Sobrescrever um par** (`Unsaved`/`Confirm`): o backend devolve 409 com `need`, o frontend pede confirmação e reenvia.
- **Acessibilidade**: skip-link (`#conteudo`), `aria-label`/`aria-expanded` no menu, navegação por teclado no grid de notas.

## Testes

- **Vitest + Testing Library** (`web/test/`): hooks e componentes puros (máscara, árvore de notas, busca) and the
  whole `vault/` layer. jsdom's `crypto` is replaced by Node's `webcrypto` in `vitest.config.ts`, because the vault
  needs real AES-GCM — a mock would prove nothing. `test/vault-node.mjs` (the repo's third implementation) is read
  straight from `process.cwd()/..` so the browser code is checked against the same bytes the Java tests check. `test/Registros.test.tsx` cobre a busca em todos os dias de `/registros` (banner, toggle de restrição ao período, destaque `<mark>` e deep-link `?dia=&entry=&q=`).
- **Playwright** (`web/e2e/`, `playwright.config.ts`): fluxo ponta a ponta no Chromium; requer `npx playwright install chromium`.
- **JUnit** (`test/`, raiz do maven): `GlobalSearchInteractorTest` cobre a agregação de `/api/search` (domínios, rotas, fallbacks, excerpt, filtro de cartão por termo e colunas carregadas uma vez), `EntrySearchTest` cobre a busca na justificativa em PostgreSQL real (case/acento-insensitive, multitermo em qualquer ordem, escape de `%`/`_`/`\` e isolamento por empresa) e `SnippetsDriftTest` garante que `Snippets.CATALOG` não divergiu do `SNIPPETS` de `web-sql`.
- ⚠️ **Build do e2e**: o teste roda contra o JAR gordo, que embute `web/dist`. Rode `npm --prefix web run build` **antes** de `mvn package`, senão o bundle servido não tem o código novo e o teste falha por um motivo enganoso.
- Rodam no CI junto com o backend (`.github/workflows/`).
- **Mudou um fluxo visível?** Atualize o teste E2E correspondente no mesmo PR.

## Glossário frontend

- **casca (shell)** — `index.html` + assets: o que o service worker cacheia.
- **chunk lazy** — código de uma aba que só baixa quando a aba abre.
- **`need`** — campo de um 409 que diz qual confirmação o backend espera (`midnight` ou `overlap`).
- **`next`** — query da página de login para voltar à rota original após logar.
