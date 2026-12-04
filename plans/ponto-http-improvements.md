# Melhorias do ponto-http — correções técnicas e novas funcionalidades

## Context

Auditoria do `ponto-tools/http` identificou 6 problemas técnicos concretos em `HttpExecutor.java`
e `HttpRoutes.java`, e levantou 5 frentes de funcionalidade (encadeamento, collection runner,
certificados/mTLS/proxy, autenticação avançada, upload/download). Todos os problemas técnicos
foram confirmados na leitura do código atual:

| Problema | Confirmação no código |
|---|---|
| Novo `HttpClient` por requisição | `HttpExecutor.send()` chama `clientBuilder...build()` a cada envio — sem pool TCP/TLS |
| Medição do tempo antes da leitura do body | `ms` calculado logo após `client.send()`, antes do loop de leitura do `InputStream` |
| `IOException` na leitura do body engolida | `catch (IOException e) { if (buf.size() < total) truncated = true; }` — resposta parcial sai como sucesso, sem `error` |
| `bodyBytes` usa `String.length()` | `HttpRoutes.send()`: `out.put("bodyBytes", res.body().length())` — errado para UTF-8 multibyte e Base64 |
| Body só texto UTF-8 | `Request.body` é `String`; `getBytes(UTF_8)` — sem upload binário/multipart |
| Builder compartilhado e mutável | campo `clientBuilder` é mutado por `send()` (`connectTimeout`, `followRedirects`) — corrida em execuções concorrentes |

Estado atual já existente (para reuso):
- Testes declarativos por requisição na UI (`http-ui/app.js`: `item.tests`, ops
  `equals/contains/regex/exists` sobre body, header e JSON path com `getJsonPath`).
- OAuth2 Authorization Code + PKCE pronto (`OAuth2Flow.java`, 440 linhas) com refresh,
  JWT decode e cofre do SO (keychain).
- Variáveis `{{chave}}` + environments, secrets no keychain, `SecurityGuard`, `CollectionStore`.
- Estrutura da collection: `folders` + `items` com `folderId` (app.js).

## Decisões confirmadas com o usuário

- **Multipart/transport**: adicionar **Apache HttpClient 5** (`httpclient5`) — migrate do
  `HttpExecutor` do JDK `HttpClient` para Apache HC5, que resolve de uma vez pooling, timeouts,
  cancelamento, multipart, mTLS e proxy com API estável.
- **AWS SigV4**: implementação própria (sem SDK).
- **Collection Runner**: server-side (Java), reavaliando os testes declarativos no servidor.
- **Escopo**: todas as 6 fases executadas em sequência nesta entrega.

## Approach

### Fase 1 — Correções técnicas (migrate HttpExecutor → Apache HttpClient 5)

Nova dependência no `ponto-tools/pom.xml`: `org.apache.httpcomponents.client5:httpclient5`
(5.4.x) + `httpcore5`. O `HttpExecutor` mantém o contrato `HttpClientPort` intacto
(`HttpModels.HttpRequest/Response` só ganha campos aditivos), mas internamente usa:

1. **Pool de clientes reaproveitável**: `PoolingHttpClientConnectionManager` +
   `CloseableHttpClient` por configuração `(proxy, TLS, redirects)` em cache
   (`ConcurrentHashMap<Key, CloseableHttpClient>`) — reaproveitamento real de TCP/TLS e
   sem builder mutável compartilhado.
2. **Tempo de resposta correto**: `elapsedMs` calculado após a leitura completa do body.
3. **Erro de leitura propagado**: `IOException` durante leitura → `Response` com `error`
   preenchido (não mais sucesso silencioso); truncamento proposital continua via flag `truncated`
   (HC5: ler com limite via `EntityUtils`/leitura manual do `HttpEntity.getContent()`).
4. **`bodyBytes` correto**: expor o tamanho real em bytes no `Response` (bytes lidos, antes do
   Base64); `HttpRoutes` usa esse campo em vez de `body().length()`.
5. **Body binário + multipart**: `Request` ganha `bodyBase64`/`contentType`; multipart real via
   `MultipartEntityBuilder` do HC5 (arquivos como base64 vindos da UI ou caminho local).
6. **Timeout cobrindo leitura do body + cancelamento real**: HC5 separa
   `RequestConfig` (connect/socket/response) e chamadas são `execute()` canceláveis via
   `CancellableContext`/close do `CloseableHttpClient` da request → botão "Cancelar" na UI via
   `POST /api/send/cancel`.

### Fase 2 — Encadeamento de requisições (pré-request / extractors)

- Cada requisição ganha bloco de "extrações": após a resposta, salvar `token`, `id`, cookies,
  campos JSON (via JSON path — port do `getJsonPath` do app.js para Java) em variáveis
  de ambiente (prefixo `$response.` ou nome escolhido).
- Padrão: requisição de autenticação → extrai `access_token` → variável `{{token}}`
  usada pelo `Authorization: Bearer {{token}}` das próximas chamadas.
- Extrair também `Set-Cookie` para cookie jar por ambiente.

### Fase 3 — Collection Runner

- Novo `CollectionRunnerInteractor` (server-side): executa os itens de uma pasta em sequência,
  reutilizando os testes declarativos já salvos (`item.tests`) — port para Java das ops
  `equals/contains/regex/exists` sobre body/header/JSON path (mesma semântica do app.js).
- Endpoint `POST /api/runner/run` (folderId, environmentId) com progresso por SSE
  (`GET /api/runner/progress`) e cancelamento (`POST /api/runner/cancel`).
- Resultado por item: status, elapsedMs, testes pass/fail, extrações aplicadas; resumo final
  (X de Y passaram). UI: botão "Run folder" no sidebar + painel de resultados.
- Opcional: delay entre requisições e "stop on failure".

### Fase 4 — Certificados, mTLS e proxy

- Config por ambiente/collection: truststore (PKCS12/jks), keystore para mTLS (client cert),
  PEM → conversão via `keytool`/BouncyCastle? (avaliar — JDK já lê PKCS12; para PEM,
  conversor interno sem nova dependência).
- Proxy por ambiente: `HttpClient.Builder.proxy(ProxySelector)` + autenticação de proxy.
- Flags por request ignoradas: certificados/redisignação resolvidos por ambiente.
- Senhas de keystores podem vir do keychain (secrets existentes).

### Fase 5 — Autenticação avançada

- **OAuth2 Client Credentials**: extender `OAuth2Flow` (novo grant, sem browser/callback;
  token direto no tokenUrl com refresh por novo client_credentials).
- **Descoberta OIDC**: dado `issuer`, buscar `/.well-known/openid-configuration` e pré-preencher
  authUrl/tokenUrl (integrar com oauthStart existente).
- **AWS Signature V4**: implementação própria (HMAC-SHA256 canonical request — ~150 linhas,
  sem SDK; as creds podem vir do keychain).
- **Cookies por ambiente**: cookie jar por connection/ambiente usando `CookieManager` do JDK,
  injetando `Cookie` nos requests e capturando `Set-Cookie`.

### Fase 6 — Upload/download de arquivos

- Multipart real (Fase 1 já prepara o transport): UI com file input, parte vai como base64
  para o servidor local (limite ~64 MB, mesmo teto de `MAX_ALLOWED_BYTES`).
- Download com streaming direto pro disco (novo modo de resposta `saveTo` com caminho local)
  quando o corpo é grande/binário — sem Base64 no JSON.
- Preview de imagens (data URL), PDF (object/embed) e texto no painel de resposta da UI.

## Files to modify

**ponto-tools (Java):**
- `src/main/java/ponto/tools/http/adapter/out/http/HttpExecutor.java` — pool de clientes,
  timer correto, erro de leitura, body binário/multipart, cancelamento.
- `src/main/java/ponto/tools/http/adapter/in/web/HttpRoutes.java` — `bodyBytes` correto,
  rotas de runner/cancel/download.
- `src/main/java/ponto/tools/http/domain/HttpModels.java` — `HttpRequest`/`HttpResponse` com
  campos novos (bodyBase64, bodyBytes, cookieJarId, tls/proxy config).
- `src/main/java/ponto/tools/http/application/usecase/SendHttpRequestInteractor.java` —
  extrações pós-resposta, cookie injection.
- **Novo** `application/usecase/CollectionRunnerInteractor.java` + `application/port/in/RunCollectionUseCase.java`.
- **Novo** `domain/DeclarativeTests.java` — port Java das ops de teste (mesma semântica do app.js).
- **Novo** `domain/JsonPath.java` — extração JSON path (port de `getJsonPath`).
- **Novo** `adapter/out/http/AwsSigV4Signer.java`, extensão de `OAuth2Flow.java`
  (client credentials + OIDC discovery).
- **Novo** `adapter/out/http/TlsConfig.java` / proxy support no `HttpExecutor` (SSLContexts do HC5).
- `src/main/java/ponto/tools/http/bootstrap/HttpTool.java` — wiring.
- `ponto-tools/pom.xml` — `httpclient5` 5.4.x (+ shade/repackaging se o build empacotar deps —
  verificar como o jar atual é montado).

**Nota de compatibilidade**: `HttpExecutorTest` usa `com.sun.net.httpserver.HttpServer` como
server fake — mantém válido; o hook de construtor `HttpExecutor(HttpClient.Builder)` vira
hook de fábrica de `CloseableHttpClient`.

**UI (`src/main/resources/http-ui/`):**
- `app.js` / `index.html` / `styles.css` — botão Run folder + painel runner, uploads
  (multipart), preview de binários, config TLS/proxy/cookies na aba de ambiente, botão Cancelar.

**Testes:**
- `HttpExecutorTest` — pool reusado (mesma instância p/ 2 requests), elapsed após body,
  erro de leitura propagado, multipart, cancelamento, TLS/Proxy.
- **Novo** `DeclarativeTestsTest`, `CollectionRunnerInteractorTest` (server fake em sequência),
  `AwsSigV4SignerTest` (vetores oficiais da AWS), `OAuth2FlowTest` (client credentials).

## Reuse

- `getJsonPath` + `runOneTest`/`testOpsFor` (app.js linhas ~1497-1580) → port para
  `domain/JsonPath.java` e `domain/DeclarativeTests.java`.
- `OAuth2Flow.java` — base para client credentials e descoberta OIDC.
- `ManageKeychainSecretUseCase` (resolução de `{{secret}}`) — para credenciais AWS e senhas
  de keystores.
- `HttpClientPort`/`SendHttpRequestUseCase` — contrato mantido (campos novos são aditivos).
- `SecurityGuard` + token por processo — novas rotas herdam o guard automaticamente.
- `MAX_ALLOWED_BYTES` (64 MB) — mesmo teto para uploads/downloads.

## Steps

- [x] Fase 1: migrate HttpExecutor para Apache HC5 (pool, timer pós-body, erro de leitura,
       bodyBytes correto, multipart, timeout+cancelamento, teste de concorrência).
- [x] Fase 2: extrações (JSON path/cookie/token) → variáveis de ambiente; UI de configuração.
- [x] Fase 3: CollectionRunnerInteractor (port dos testes declarativos), SSE de progresso, cancelamento, painel UI.
- [x] Fase 4: truststore/keystore/mTLS + proxy por ambiente; UI.
- [x] Fase 5: OAuth2 client credentials, OIDC discovery, AWS SigV4, cookie jar por ambiente.
- [x] Fase 6: upload multipart real na UI, download streaming para disco, previews (imagem/PDF/texto).
- [x] `cd ponto-tools && mvn -B test` verde; build do jar; smoke manual.
- [ ] Commit (convenção `feat(http): ...` do repositório) e `git push origin`.
- [ ] Deploy: `./deploy/deploy.sh` (deploy.py) — build+verify completo, empacota
      `ponto-tools.jar` em `web/public/downloads/` e publica no host remoto.

## Verification

1. **Fase 1**: duas requisições seguidas ao mesmo host reusam conexão (log/`-Djdk.httpclient`
   ou teste com contador); resposta lenta no body mostra `elapsedMs` ≥ tempo de leitura;
   servidor que cai no meio do body retorna `error` não-nulo; upload binário chega íntegro
   (comparar hash); botão Cancelar interrompe request pendente.
2. **Fase 2**: request de login extrai token; próxima request envia `Bearer {{token}}`
   resolvido; teste automatizado confirma.
3. **Fase 3**: rodar pasta com 3 requests (login → criar → listar) contra server fake;
   runner reporta 3/3 com testes declarativos avaliados no servidor.
4. **Fase 4**: mTLS contra servidor de teste com client cert; proxy HTTP via servidor fake.
5. **Fase 5**: client credentials contra token endpoint fake; SigV4 passa vetores da AWS;
   cookies persistem entre requests do mesmo ambiente.
6. **Fase 6**: upload de arquivo binário via UI; download de arquivo > 8 MB salvo em disco
   sem truncar (com aviso se acima do limite).
7. **Deploy**: `./deploy/deploy.sh` conclui sem erro (todos os verify/tests inclusos) e o
   `ponto-tools.jar` novo fica disponível em `web/public/downloads/` no host remoto; `git status`
   limpo após commit+push.

## Riscos / notas

- **Migração HC5**: maior risco da Fase 1 — headers restritos, redirects (`LaxRedirectStrategy`
  para cross-protocol), HTTP/2 desligado por padrão no HC5 (equivalente ao `NORMAL` do JDK para
  o caso de uso) e mapeamento de `HttpResponse.BodyHandlers` → leitura de `HttpEntity`.
- Cancelamento real: manter `send()` síncrona para os callers; internamente registrar a
  execução em mapa `requestId → execução` para o `POST /api/send/cancel`.
- AWS SigV4 próprio: validar contra os vetores de teste oficiais da AWS (`AwsSigV4SignerTest`).
- Conversão PEM→PKCS12 sem BouncyCastle: usar `openssl` quando disponível (WSL2/Windows via
  Wsl) ou `keytool -importpkcs12`; fallback documentado.
- Empacotamento: confirmar se o jar é uber-jar (shade) — HC5 precisa entrar no pacote final.