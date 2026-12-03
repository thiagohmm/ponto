# Plan — Sincronizar conexões do ponto-sql como as do ponto-http

## Objetivo

As conexões do **ponto-sql** (client local em `127.0.0.1:1990`, web-sql React) devem sincronizar com o banco do Ponto (servidor) do mesmo jeito que a collection do **ponto-http** sincroniza — salvar no Postgres da empresa e puxar/empurrar via endpoints `/api/sql-client/connections`.

## Estado atual

### ponto-http (referência)
- **Java** (`RemoteSync.java`): lê/grava config em `~/.local/share/ponto-http/remote.json`. Faz login no servidor e sincroniza via `GET/PUT /api/http-client/collection?companyId=N`.
- **Java** (`HttpRoutes.java`): expõe `/api/remote` (GET/PUT), `/api/remote/pull` (POST), `/api/remote/push` (POST).
- **Java** (`RemoteSyncInteractor`): inbound port.
- **Web** (`HttpClientRoutes.java`): `GET/PUT /api/http-client/collection` autenticado, backed por `HttpClientStore` (tabela `http_client_collection`).
- **Frontend** (`http-ui/app.js`): dialog "Sync com o Ponto", polling a cada 2s, auto-push debounce 250ms.

### ponto-sql (alvo)
- Conexões salvas em `~/.local/share/ponto-sql/connections.json` (via `SqlStore.java`).
- Senhas em `~/.local/share/ponto-sql/passwords.json` (keychain ou fallback file).
- `SqlProfileStorePort` interface.
- **Zero sync** — nenhum componente de remote sync existe.

## Decisões do usuário

- **Escopo**: Apenas conexões (metadata + segredos criptografados)
- **Segredos**: SIM, sync com criptografia (AES-256-GCM por conexão)
- **Conflito**: Servidor vence (igual http-client)
- **Automático**: Polling 2s + auto-push 250ms debounce (igual http-client)

## Escopo

### 1. Servidor (web app — `ponto` backend)
- Tabela `sql_client_connections`: `company_id INTEGER PRIMARY KEY`, `blob TEXT`, `revision BIGINT`, `crea`, `upd`.
- `SqlClientStore`: `load()` / `save(blob)` por empresa (igual `HttpClientStore`).
- `SqlClientRoutes`: `GET/PUT /api/sql-client/connections` autenticado.
- `SqlClientCollectionInteractor` (get/save).
- Migration adicionando a tabela + wiring no `PontoApplication`.
- Key de criptografia por empresa (armazenada no servidor).

### 2. Ponto-tools (Java — ponto-sql client)
- `SqlRemoteSync` (novo): lê/grava `~/.local/share/ponto-sql/remote.json`, faz login e sincroniza via `GET/PUT /api/sql-client/connections?companyId=N`.
- `ManageSqlRemoteSyncUseCase` + `SqlRemoteSyncInteractor`.
- `SqlRoutes`: adicionar `/api/remote` (GET/PUT), `/api/remote/pull` (POST), `/api/remote/push` (POST).
- `SqlToolScope`: adicionar `manageRemoteSync()`.
- `SqlToolApplication`: injetar `SqlRemoteSync`.

### 3. Web-sql (React — frontend)
- **Sync button** no header com badge "local" (igual ponto-http).
- **Sync dialog** (React modal): URL, user, password, companyId, enabled, status, botões Baixar/Enviar/Salvar.
- **Polling**: a cada 2s (quando tab visível) — puxa do servidor se revision maior.
- **Auto-push**: debounce 250ms após salvar/excluir conexão.
- **Bootstrap**: no mount, se remote configurado → pull; senão → carregar local.
- Botão "Sync" na tela de conexões com status.

### 4. Segurança (segredos criptografados)
- AES-256-GCM por conexão (key derivada de HMAC do secret do Ponto).
- BLOB contém `passwordEnc`, `sslKeyPasswordEnc`, etc. (todos criptografados).
- Client decriptografa no `load()` e re-criptografa no `push()`.
- Revision: push remover revision/upd antes de enviar (igual HTTP).
- Conflitos: revision decide — servidor sempre vence.

## Fases de implementação

1. **Server-side**: migration + SqlClientStore + SqlClientRoutes + use cases + tipos.
2. **ponto-tools**: SqlRemoteSync + ports + routes.
3. **web-sql**: sync dialog + polling + auto-push.
4. **Build + package + deploy**.

## Arquivos

- **Novos (web app)**: `SqlClientStore.java`, `SqlClientRoutes.java`, `GetSqlClientConnectionsInteractor.java`, `SaveSqlClientConnectionsInteractor.java`, `SqlClientCollectionRepository.java`, `GetSqlClientConnectionsQuery.java`, `SaveSqlClientConnectionsUseCase.java`
- **Novos (ponto-tools)**: `SqlRemoteSync.java`, `ManageSqlRemoteSyncUseCase.java`, `SqlRemoteSyncInteractor.java`, `SqlRemoteSyncPort.java`
- **Modificar (web app)**: `Migrations.java` (tabela), `PontoApplication.java` (wiring), `CompanyScope.java` (methods), `Db.java` (Migrations)
- **Modificar (ponto-tools)**: `SqlToolScope.java`, `SqlToolApplication.java`, `SqlRoutes.java`, `SqlTool.java` (injeção)
- **Modificar (web-sql)**: `App.tsx` (sync header), `screens/Editor.tsx` (sync dialog + polling), `api.ts` (sync endpoints), `styles.css` (sync dialog styles)
- **Modificar (web app UI)**: `SqlClient.tsx` (mention sync, like HttpClient)
- **Docs**: `docs/frontend.md`, `docs/arquitetura.md`, `README.md`
