# Evolução do cliente HTTP (`http-tool/`) — variáveis, OAuth2/JWT, OpenAPI, histórico e cofre

## Context

O cliente HTTP local (`ponto-http`, Java 17+, Javalin + UI vanilla JS) hoje tem: collection com pastas e
requisições, variáveis de collection/environment/requisição com interpolação `{{chave}}`, auth
(Basic/Bearer/API Key), exportação/importação cURL e Postman v2.1, histórico local do navegador (30 itens) e
sync com o banco do Ponto via HTTP. O objetivo é evoluí-lo com:

1. **Variáveis ligadas ao cofre** (OS keychain) para secrets sem texto inline;
2. **Autenticação OAuth2 (Authorization Code + PKCE)** com refresh automático e decodificação de JWT;
3. **Importação OpenAPI 3.x** (arquivo + URL, JSON e YAML);
4. **Histórico mais rico** (retenção maior + reuso);
5. **Integração com o keychain do sistema operacional** (macOS Keychain, Windows Credential Manager,
   libsecret/Secret Service no Linux).

Escopo confirmado: tudo de uma vez, em fases sequenciais. "Cofre" = keychain do SO (não um cofre interno).
OAuth2 = Authorization Code + PKCE (incl. app cliente público; client_secret opcional para confidential).
OpenAPI = 3.x, arquivo + URL, com SnakeYAML permitido (nova dependência).

## Decisões confirmadas com o usuário

- Escopo: as 5 áreas em um plano só, em fases (Fase 1 → 5).
- OAuth2/JWT: Authorization Code + PKCE, refresh automático, decode de JWT.
- Cofre: keychain do sistema operacional.
- OpenAPI: 3.x, arquivo + URL; aceitar SnakeYAML no `http-tool/pom.xml`.
- Variáveis: sistema atual + valor vindo do keychain (referência, não texto).
- Histórico: mais retenção + reuso (restaurar/reenviar).

## Approach (recomendado)

### Fase 1 — Camada de keychain (`Keychain` + adapters)
Nova classe `ponto.http.Keychain` (e adapters) com interface abstrata:

```java
interface SecretStore {
    boolean available();
    String get(String service, String account);      // null se ausente
    void put(String service, String account, String secret);
    void delete(String service, String account);
}
```

- macOS: `security find-generic-password -s <service> -a <account> -w` / `security add-generic-password -s ... -a ... -w ... -U` (`security` já existe e é o padrão).
- Linux: `secret-tool store/lookup/clear --label=<service> service <service> account <account>` (Secret Service/libsecret; secret via stdin).
- Windows: Credential Manager via **JNA** (`CredReadW`/`CredWriteW`/`CredDeleteW`) — `cmdkey` não tem leitura; JNA é a única forma limpa de ler de volta. Fallback documentado.
- Escopo: service = `ponto-http`, account = chave nomeada pelo usuário. Testes usam um `SecretStore` fake (em memória), nunca o keychain real.

Endpoints: `GET /api/keychain/resolve?service=&account=` (resolve para o pipeline de envio),
`PUT /api/keychain/set` e `DELETE /api/keychain/delete` (somente servidor; nunca exposto de volta ao browser).

### Fase 2 — Variáveis ligadas ao cofre
- Na UI (aba Variables/Environments), cada variável passa a aceitar um flag **secret**: o valor fica no
  keychain sob a chave da variável; a coleção guarda apenas `{ "key", "secret": true }`.
- Na interpolação de envio (servidor, antes do `HttpExecutor`), `{{chave}}` cujo valor é secret é
  resolvido via `Keychain`. O browser só conhece a referência, nunca o secret.
- Histórico não persiste secrets (já serializa só a referência).

### Fase 3 — OAuth2 (Authorization Code + PKCE) + JWT
Nova classe `ponto.http.OAuth2Flow`:

- Gera `code_verifier` (256 bits) + `code_challenge` (S256, SHA-256) e `state` aleatórios (anti-CSRF).
- Sobe um callback server local em porta efêmera (`com.sun.net.httpserver.HttpServer`, já disponível —
  os testes usam `com.sun.net.httpserver.HttpServer`), abre o browser no Windows
  (`Wsl.openWindowsBrowser` / `open`/`xdg-open`).
- `GET /api/oauth/callback?code=&state=` → exchange POST em `tokenUrl` (`grant_type=authorization_code`,
  `code_verifier`, `client_id`, `client_secret` opcional) → guarda `access_token`, `refresh_token` e
  expiração no keychain (Fase 1). Página de "concluído" fechada pelo usuário.
- **Refresh automático**: ao enviar, se o token estiver expirado/401, faz POST de `refresh_token`.
- **Decode de JWT**: parse de `id_token`/`access_token` (header/payload base64url), valida `exp`,
  exibe claims na UI (iss, sub, aud, exp, scope, name, email).
- Configuração de conexão por request/collection (`auth.type="oauth2"`): `authUrl`, `tokenUrl`,
  `clientId`, `scopes`, `pkce=true`, `redirectUri` = `http://127.0.0.1:<porta>/api/oauth/callback`.
  Opcional: descoberta via `/.well-known/openid-configuration` (se o usuário preferir preencher à mão).

Endpoints: `POST /api/oauth/start` ({ connectionId, authorizeUrl }), `GET /api/oauth/callback`,
`GET /api/oauth/status?connectionId=` ({ connected, expiresIn, claims }), `POST /api/oauth/refresh`,
`POST /api/oauth/disconnect`.

### Fase 4 — Importação OpenAPI 3.x (arquivo + URL)
- Novo `ponto.http.OpenApiImporter`: parse YAML via **SnakeYAML** (nova dependência no `pom.xml`) ou JSON
  nativo; valida `openapi`/`swagger` 3.x (rejeita Swagger 2.0 com mensagem clara).
- Cria collection items: `servers[0]` (ou seleção do usuário) + `path` + method; path/query params
  viram variáveis `{{param}}` (collection variables); request body a partir do `content` (JSON preferido),
  exemplo sintetizado a partir do schema (`example`/`examples`/tipos).
- Mapa de security → auth: `oauth2` → `oauth2` (Fase 3); `apiKey` → apiKey; `http.basic` → basic;
  `http` bearer → bearer; `openIdConnect` → oauth2.
- Endpoint: `POST /api/openapi/import` `{ specUrl? , specText? , baseUrl? }` → `{ name, requests, folders }`
  (ex.: pastas por `tags`). Na UI: botão no sidebar + dialog (URL ou file input .json/.yaml, seletor de
  server, botão Importar).

### Fase 5 — Histórico mais rico e reuso
- Retenção: 30 → **100** entradas.
- Cada entrada guarda também status, elapsed, tamanho e **preview do corpo** da resposta (limitado,
  ex. 8 KB, só metadata — sem segredos).
- Reuso: "Restaurar" (cria nova request) + **"Reenviar"** (envia novamente imediatamente).
- Página de histórico: listar com filtros/ordenação (mais recente) e contador.

## Files to modify/new

**http-tool (Java):**

- **Novo** `src/main/java/ponto/http/Keychain.java` — `SecretStore` interface + `available()`.
- **Novo** `src/main/java/ponto/http/KeychainMac.java`, `KeychainLinux.java`, `KeychainWindows.java` (JNA).
- **Novo** `src/main/java/ponto/http/OAuth2Flow.java` — PKCE, callback server, exchange, refresh, JWT decode.
- **Novo** `src/main/java/ponto/http/OpenApiImporter.java` — parse OpenAPI 3.x (SnakeYAML) → drafts.
- `src/main/java/ponto/http/HttpRoutes.java` — rotas `/api/keychain/*`, `/api/oauth/*`, `/api/openapi/import`;
  resolução de secrets no pipeline de envio; aplicação do token OAuth2 antes de `HttpExecutor`.
- `src/main/java/ponto/http/HttpTool.java` — wiring das novas dependências.
- `src/main/java/ponto/http/HttpExecutor.java` — sem mudança de contrato (`Request`/`Response` intactos).
- `pom.xml` — SnakeYAML; JNA (Windows); testes.

**UI (http-ui/):**

- `app.js` — novas seções na aba Auth (OAuth2), Variables (secret), import OpenAPI, histórico expandido,
  decodificação de JWT (dialog).
- `index.html` — novos controles/dialogs (OAuth2, OpenAPI import, histórico mais rico).
- `styles.css` — estilos novos.

**Testes (http-tool/src/test/java/ponto/http/):**

- `OAuth2FlowTest` — PKCE generation (determinístico), JWT decode (tokens de teste), exchange/refresh
  (server fake), callback state.
- `OpenApiImporterTest` — parse YAML/JSON 3.x, criação de requests, path/query/body, security mapping.
- `KeychainTest` — adapter fake; (opcional) verificação de `available()` por OS.
- `HttpExecutorTest` — manter; adicionar caso "secret no header não aparece em resposta/log".

## Reuse

- `com.sun.net.httpserver.HttpServer` (já usado nos testes de `HttpExecutorTest`) para o callback OAuth2.
- `Wsl.openWindowsBrowser` (ou `xdg-open`/`open`) para abrir o browser no WSL2.
- Padrão de secrets clássico: nunca persistir secret em collection.json — espelha `RemoteSync.Config`
  com `chmod 600` e `CollectionStore` (arquivo owner-only).
- Estrutura de dialogs e API calls existentes em `app.js` (`apiFetch`, `switchTab`).

## Steps

- [x] Fase 1: `SecretStore` interface + adapters macOS/Linux; `/api/keychain/*`; tests.
- [x] Fase 1b: adapter Windows (JNA) ou fallback documentado; tests de `available()`.
- [x] Fase 2: UI Variables com flag secret; resolução no pipeline de envio; tests.
- [x] Fase 3: `OAuth2Flow` (PKCE, callback server, exchange, refresh, JWT decode); `/api/oauth/*`; UI; tests.
- [x] Fase 4: `OpenApiImporter` (SnakeYAML); `/api/openapi/import`; UI (import dialog); tests.
- [x] Fase 5: histórico expandido (100 itens, response preview, Reenviar); UI; tests.
- [x] Rodar `cd http-tool && mvn -B test`, `cd .. && npm --prefix web test` (smoke) e build do jar.

## Verification

1. **Keychain**: criar variável secret na UI; enviá-la; o header chega ao alvo com o valor real; o valor
   nunca aparece no `collection.json` nem no `app.js`.
2. **OAuth2**: configurar conexão (auth/token URL, client_id); "Conectar" → abre browser; callback em
   127.0.0.1 recebe `code`; exchange; resposta 200 com claims; token expirado → refresh automático;
   decodificar JWT mostra payload válido.
3. **OpenAPI**: importar spec 3.x de arquivo e de URL; collection ganha requests por tag/path; path
   params viram `{{var}}`; security scheme vira auth correspondente.
4. **Histórico**: 100 entradas capturam status/elapsed/tamanho/preview; "Reenviar" reenvia a requisição.
5. **Build**: `mvn -B test` verde em `http-tool`; `java -jar target/ponto-http.jar` sobe; UI abre.

## Riscos / notas

- **Windows keychain**: JNA é a melhor opção para read-back; alternativa = manter só macOS/Linux no v1
  e documentar. Decidir antes da Fase 1b.
- **Callback em WSL2**: browser Windows alcança 127.0.0.1 via localhost forwarding (já usado pela UI);
  se falhar, usar IP do Windows (`Wsl.windowsHostIp()`).
- **Redirect URI**: precisa ser igual ao cadastrado no provedor (tipicamente `http://127.0.0.1:<porta>/...`);
  PKCE permite `127.0.0.1`.
- **Secrets**: o browser jamais vê o secret; o server resolve localmente. O `/api/keychain/resolve`
  exige token (mesmo padrão `SecurityGuard`).
