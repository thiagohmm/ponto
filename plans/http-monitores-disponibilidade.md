# Monitores de disponibilidade do cliente HTTP (`ponto-tools`)

## Context

O cliente HTTP local (`ponto-http`, empacotado em `ponto-tools.jar`) já sabe
executar requisições: coleção de items, variáveis com interpolação `{{chave}}`,
auth (none/basic/bearer/apiKey/oauth2/aws4), SSL/proxy, formulários, extrações e
testes declarativos. O objetivo deste trabalho foi transformar **uma requisição
já existente em um monitor de disponibilidade** que roda no servidor, em
segundo plano, mesmo com o navegador fechado.

Escopo funcional pedido:

- Criar / editar / excluir / pausar / retomar monitores.
- Configurar: nome, requisição de origem (item da coleção) ou URL manual,
  intervalo (s), timeout, status HTTP esperado, tempo máximo de resposta, número
  de falhas consecutivas para marcar DOWN e validação opcional de um campo JSON.
- Estados: `PENDING`, `HEALTHY`, `DEGRADED`, `DOWN`, `PAUSED`.
- Persistir histórico de execuções (data/hora, status HTTP, tempo de resposta,
  resultado da validação, mensagem de erro sanitizada) e incidentes.
- UI com lista de monitores, indicadores de saúde, última/próxima execução,
  % de disponibilidade 24h, latência média e P95, gráfico de latência, histórico
  de incidentes e execução manual.

Restrições técnicas atendidas: agendador no backend (não depende do navegador);
nunca sobrepor execuções do mesmo monitor (inclusive manuais); monitores
diferentes concorrentes com limite global configurável; restart não apaga
configuração nem duplica execuções; pausar/excluir durante execução sem recursos
órfãos; shutdown gracioso; retenção configurável do histórico; reuso do cliente
HTTP, autenticação, variáveis de ambiente e persistência existentes; nunca
persistir tokens/senhas/headers sensíveis em histórico ou logs; testes sem
requisições reais; preservar arquitetura, convenções e identidade visual; evitar
dependências novas.

## Arquitetura

Tudo dentro do módulo `ponto-tools`, pacote `ponto.tools.http.*`, respeitando a
fitness function `HexagonalArchitectureTest` (domínio puro; `application` sem
framework; `adapter/in` não depende de `application/usecase`; `adapter/out` sem
Javalin nem usecases).

```
domain/            (puro, sem I/O)
  MonitorModels.java     MonitorState, MonitorConfig, MonitorRun, MonitorIncident,
                         MonitorStats(+EMPTY), MonitorRuntime, Monitor
  MonitorRules.java      afterRun (máquina de estados), jsonMatches, stats (P95)
  MonitorSanitize.java   sanitize/looksSensitive (proteção de sensíveis)

application/
  port/in/
    ManageMonitorsUseCase.java   create/update/delete/pause/resume/runNow + MonitorInput
    GetMonitorsQuery.java        list/get/history/incidents
    MonitorNotFoundException.java  (fica em port/in — adapter/in não pode ver usecase)
    HttpToolScope.java           (+ manageMonitors()/getMonitors())
  port/out/
    MonitorStorePort.java        saveMonitors/loadMonitors
  usecase/
    ItemRequestFactory.java      interpretação de um item da coleção → SendCommand
                                 (extraída do runner p/ runner e monitores usarem igual)
    MonitorCodec.java            Monitor ⇆ Map (persistência + views da API)
    MonitorEngine.java           agendador + executor + máquina de estados
    CollectionRunnerInteractor.java  (refactor: passa a usar ItemRequestFactory)

adapter/
  in/web/HttpRoutes.java         rotas /api/monitors* (autenticação é filtro global)
  out/storage/MonitorStore.java  monitors.json ao lado de collection.json (escrita atômica)

bootstrap/
  HttpToolApplication.java       constrói o MonitorEngine (8 args; 7 delega)
  HttpTool.java                  startMonitors() + shutdown hook "monitors-shutdown"
```

### Modelo de concorrência (`MonitorEngine`)

- **Um ticker** (thread daemon) acorda a cada 1s e submete os monitores vencidos
  a um **pool limitado** (`PONTO_MONITORS_CONCURRENCY`, default 4). Monitores
  diferentes rodam em paralelo; o mesmo nunca se sobrepõe.
- A flag `running` é reservada **sob o lock** no momento do submit, então uma
  execução agendada e uma manual jamais começam juntas.
- Cada monitor tem um **contador de geração**, incrementado em
  pause/resume/delete/update. Uma execução que termina depois de um bump é
  **descartada**: resultado obsoleto nunca sobrescreve o estado atual.
- **Pausar/excluir cancela** a requisição HTTP em voo via
  `SendHttpRequestUseCase.cancel(requestId)` — sem recursos órfãos.
- **`close()`** (shutdown hook) cancela execuções em voo, drena o pool com um
  período de graça e persiste uma última vez.

### Reuso do cliente HTTP

`ItemRequestFactory` foi extraída do `CollectionRunnerInteractor` para que o
runner de coleção e o motor de monitores interpretem items **idênticamente**
(interpolação `{{var}}`, auth none/basic/bearer/apiKey/oauth2/aws4, SSL/proxy,
form bodies, secret vars, cookie jar, conexão OAuth2). Monitores reusam as
variáveis da coleção + ambiente ativo (`varsFrom` replica o runner) e o mesmo
`SendHttpRequestUseCase`/`HttpExecutor`. Nenhuma dependência nova foi adicionada.

### Persistência

`MonitorStore` grava `monitors.json` no mesmo diretório de `collection.json`
(`PONTO_HTTP_DATA`), usando o mesmo padrão de **escrita atômica** (arquivo
temporário + rename) do `CollectionStore`. `MonitorCodec` serializa config +
runtime (estado, falhas consecutivas, histórico, incidentes). A leitura é
**tolerante a falha**: arquivo ausente/corrompido/vazio/versão futura nunca
impede o app de subir (carrega vazio e mantém o arquivo). Falha de gravação não
derruba o motor (loga em `System.err`).

## API REST

Autenticação: mesmo filtro global (`X-Ponto-Token`) das demais rotas.

| Método | Rota | Descrição |
|---|---|---|
| GET | `/api/monitors` | lista monitores (view + stats 24h) |
| POST | `/api/monitors` | cria |
| GET | `/api/monitors/{id}` | detalhe (view + stats + lastRun) |
| PUT | `/api/monitors/{id}` | atualiza (preserva runtime) |
| DELETE | `/api/monitors/{id}` | exclui monitor + histórico |
| POST | `/api/monitors/{id}/pause` | pausa |
| POST | `/api/monitors/{id}/resume` | retoma |
| POST | `/api/monitors/{id}/run` | execução manual (não sobreposta) |
| GET | `/api/monitors/{id}/history?limit=N` | histórico (mais recente primeiro) |
| GET | `/api/monitors/{id}/incidents` | incidentes |

Erros: `MonitorNotFoundException`→404, `IllegalArgumentException`→400,
`IllegalStateException`→409. `run` retorna `{ok:true, queued:true}`.

## Configuração (env vars)

| Variável | Default | Faixa | Efeito |
|---|---|---|---|
| `PONTO_MONITORS_CONCURRENCY` | 4 | 1–64 | limite global de execuções simultâneas |
| `PONTO_MONITORS_HISTORY_LIMIT` | 5000 | 10–100000 | retenção por contagem de execuções |
| `PONTO_MONITORS_HISTORY_DAYS` | 7 | 1–365 | retenção por idade |
| `PONTO_MONITORS_MIN_INTERVAL` | 5 | 1–3600 | intervalo mínimo aceito |

Defaults de config por monitor: `expectedStatus=200`, `maxResponseMs=5000`,
`failureThreshold=3`, `timeoutSeconds=30`, `intervalSeconds=60`. Validações: nome
obrigatório ≤120; intervalo entre `minIntervalSeconds` e 86400; timeout 1–300;
expectedStatus 100–599; maxResponseMs 1–600000; failureThreshold 1–50.

## UI

Botão 💓 na barra lateral abre o diálogo de monitores (vanilla JS/CSS, sem libs,
seguindo os tokens existentes). Lista com dot de estado, badge, resumo da
requisição, % disponibilidade 24h, latência média/P95, última e próxima execução
e falhas consecutivas. Painel de detalhe com estatísticas, **gráfico de latência
desenhado manualmente em canvas 2D** (barras ok/lenta/falha + linha tracejada do
limite), lista de incidentes e últimas execuções. Editor cria monitor a partir de
um item da coleção (snapshot) ou de URL manual, com todos os campos. Polling a
cada 4s enquanto o diálogo está aberto (limpo no evento `close`) — sem
WebSockets/SSE, zero dependências novas.

## Decisões sobre comportamentos não especificados

Estas decisões preenchem lacunas do enunciado; todas estão cobertas por testes.

### 1. Intervalos perdidos (restart / máquina suspensa)

**Não há backfill.** Se o processo estava fora do ar (ou o computador dormiu) e
deixou de executar o monitor N vezes, essas execuções **não são simuladas nem
registradas**. No `start()`, o `nextRunAt` é recalculado como `now` (ou
`lastRunAt + interval`, o que for maior), então o monitor executa **uma vez no
primeiro tick** e segue o cadência normal a partir daí. Motivo: fabricar
execuções falsas poluiria a disponibilidade e a latência com dados que não
aconteceram. O histórico preserva apenas execuções reais.

### 2. Alterações durante a execução

- **Update**: substitui a config inteira **preservando o runtime** (histórico,
  incidentes, estado, falhas consecutivas). A execução em voo termina com a
  config antiga, mas seu resultado é **descartado** (bump de geração); a nova
  config vale a partir da próxima execução.
- **Pause/delete durante execução**: incrementam a geração (descartando o
  resultado em voo) e **cancelam** a requisição HTTP. Pausar guarda o estado
  anterior em `resumeState`; retomar restaura esse estado (ou `PENDING` se não
  houver) e agenda a próxima execução sem backfill do período pausado.
- **Uma execução que já commitou antes do pause/delete** permanece no histórico
  (foi de fato executada). O que se descarta é somente o resultado de execuções
  que terminam **depois** da mudança.

### 3. Ausência de histórico

Monitor novo (ou sem execuções nas últimas 24h) tem `stats` = `MonitorStats.EMPTY`
(todos os indicadores `null`) e `lastRun` = `null`. A UI mostra `—` e
"sem execuções" em vez de 0% ou 0 ms — **zero execuções não é 0% de
disponibilidade**. `history` e `incidents` retornam lista vazia. A retenção
(descarte por idade/contagem) também pode esvaziar o histórico de monitores
antigos; nesse caso os indicadores voltam a `—` até a próxima execução.

### 4. Máquina de estados (`MonitorRules.afterRun`)

- Execução **ok** → `HEALTHY`; se excedeu `maxResponseMs` → `DEGRADED`.
- Execução **falhou** → só vai para `DOWN` quando `consecutiveFailures` atinge
  `failureThreshold`; abaixo do limiar **mantém o estado anterior** (evita DOWN
  por piscada única). `PENDING` permanece até haver um resultado conclusivo.
- `PAUSED` nunca transiciona (monitor pausado não executa).
- Uma execução ok reseta `consecutiveFailures` a zero (recuperação imediata).
- Incidente é **aberto** na transição para `DOWN` e **fechado** (com `endedAt`)
  na primeira saída de `DOWN`.

### 5. Proteção de sensíveis (`MonitorSanitize`)

O histórico **nunca** armazena headers, corpo ou a URL completa da requisição
(estruturalmente). Para mensagens de erro livres (exceções de stacks HTTP podem
conter URL com token na query, credencial `user:***@host` ou valor de header),
`sanitize` remove caracteres de controle, **mascara** valores `Bearer`, pares
`chave=*** Cuja chave pareça sensível (token, secret, password, api key,
signature, cookie, x-amz-*, authorization…) e credenciais embutidas em URL, e
trunca a 280 caracteres. `looksSensitive` é usado nos testes para afirmar que
nenhum segredo vaza. O `requestSummary` exposto na API/UI mostra apenas
`MÉTODO url` — nunca headers/corpo.

### 6. Validação JSON

`jsonPath` em branco desliga a validação (`validation="skip"`). Com `jsonExpect`
em branco, o campo só precisa **existir**; caso contrário a forma string do valor
deve **bater exatamente**. Validação só roda quando o status HTTP já está ok.
Resultado gravado em `validation`: `skip` / `pass` / `fail`.

## Arquivos

**Novos (11 main + 5 teste):** `MonitorModels`, `MonitorRules`,
`MonitorSanitize` (domain); `ManageMonitorsUseCase`, `GetMonitorsQuery`,
`MonitorNotFoundException`, `MonitorStorePort` (ports); `ItemRequestFactory`,
`MonitorCodec`, `MonitorEngine` (usecase); `MonitorStore` (adapter/out);
`MonitorStoreTest`, `MonitorCodecTest`, `MonitorEngineTest`, `MonitorRulesTest`,
`MonitorSanitizeTest` (test).

**Modificados (8):** `HttpRoutes` (rotas), `HttpToolScope` (escopo),
`CollectionRunnerInteractor` (refactor p/ `ItemRequestFactory`), `HttpTool`
(start/shutdown do motor), `HttpToolApplication` (wiring), `index.html`, `app.js`,
`styles.css` (UI).

## Testes

Sem requisições reais: `MonitorEngineTest` sobe um
`com.sun.net.httpserver.HttpServer` local e usa um `SendHttpRequestUseCase`
controlado; as demais são testes de domínio/unitários puros.

| Teste | Casos | Cobre |
|---|---|---|
| `MonitorRulesTest` | 12 | transições de estado, falhas consecutivas/recuperação, DEGRADED, validação JSON, disponibilidade/P95, janela vazia |
| `MonitorEngineTest` | 17 | criação, snapshot, HEALTHY/DOWN/recuperação/incidente, DEGRADED, validação JSON, não-sobreposição (agendada×manual), pause/delete/update durante run, concorrência com limite, restart sem duplicatas, prune de histórico, sanitização, timeout contra servidor local |
| `MonitorSanitizeTest` | 9 | mascaramento de bearer/URL-cred/KVs sensíveis, truncamento, `looksSensitive` |
| `MonitorCodecTest` | 10 | round-trip, shape do arquivo, lixo/caminho feliz, enum desconhecido, `requestSummary` sem vazar headers/body, histórico mutável |
| `MonitorStoreTest` | 9 | round-trip, idempotência, arquivo corrompido/vazio/versão futura, diretórios aninhados, caminho default |

**57 testes novos; suíte completa: 226 testes, 0 falhas (BUILD SUCCESS).**
`HexagonalArchitectureTest` (fitness function): 4/4.

## Limitações / pendências reais

- **Sem notificação push**: a UI atualiza por polling (4s) com o diálogo aberto.
  Não há alertas externos (e-mail/webhook) quando um monitor cai — fora do escopo.
- **Gráfico só com o diálogo aberto**: o canvas é desenhado sob demanda; não há
  renderização fora da tela do monitores.
- **Monitor manual guarda apenas método+URL**: editar um monitor manual na UI o
  reconstrói com método+URL (headers/body não são expostos no editor manual).
  Monitores de coleção guardam snapshot completo do item.
- **Relojéado de 1s**: a granularidade do agendamento é 1s (ticker). Intervalos
  menores que isso não são suportados (e o mínimo é configurável via env).
- **Histórico em memória + arquivo**: todo o histórico ativo vive em memória e é
  persistido como um JSON único; para volumes muito grandes (dezenas de milhares
  de execuções por monitor) um banco seria mais adequado — a retenção
  configurável mitiga isso dentro do escopo atual.
- **`replaceAll` na sanitização de ids**: o id de conexão OAuth2 de um monitor é
  sanitizado com `replaceAll` (todos os caracteres inválidos), ligeiramente mais
  estrito que o `replaceFirst` original do runner — comportamento equivalente
  para ids limpos e estritamente mais seguro para ids sujos.