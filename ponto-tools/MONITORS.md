# Monitores de disponibilidade (ponto-http)

Monitores transformam uma requisição da collection em uma verificação
periódica executada **no backend** (`MonitorManager`), mesmo com o navegador
fechado. A UI apenas consulta o estado via REST.

## Arquitetura

| Camada | Componente | Papel |
| --- | --- | --- |
| Domínio puro | `domain/monitor/MonitorDomain`, `MonitorEvaluator` | Config/estado, classificação de resultado, estatísticas, sanitização |
| Aplicação | `application/usecase/MonitorManager`, `ItemRequestBuilder` | CRUD, agendador, concorrência, gerações |
| Adapter out | `adapter/out/storage/MonitorStore` | `monitors.json` ao lado de `collection.json`, escrita atômica |
| Adapter in | `adapter/in/web/MonitorRoutes` | `/api/monitors*` |

A execução reutiliza `SendHttpRequestUseCase` (mesmo caminho da UI/runner):
variáveis de collection/environment, segredos do keychain, OAuth2, SigV4,
auth (bearer/basic/api-key), proxy/SSL e cookie jars. O timeout do monitor
tem precedência sobre o timeout da requisição.

## Estados e classificação

- `SUCCESS` (status esperado + dentro da latência + validação JSON ok) →
  `HEALTHY`, zera falhas consecutivas.
- `DEGRADED` (status esperado mas latência acima do máximo) → `DEGRADED`,
  zera falhas consecutivas (o endpoint respondeu).
- `FAILURE` (erro de rede/timeout, status inesperado ou JSON inválido) →
  incrementa falhas consecutivas; abaixo do limiar `DEGRADED`, ao atingir →
  `DOWN`.
- `PAUSED` ao pausar; `PENDING` ao criar/retomar (reavaliado na próxima
  execução).

Disponibilidade 24h = fração de `SUCCESS` nas execuções das últimas 24h
(`null` — exibido como "—" — quando não há execuções). P95 usa o método
nearest-rank sobre a mesma janela. Incidentes são sequências máximas de
falhas consecutivas.

## Garantias

- **Sem sobreposição**: conjunto de execuções em andamento por monitor +
  semáforo global configurável (`maxConcurrency`, padrão 4).
- **Sem órfãos / sem sobrescrita**: cada CRUD/pausa/exclusão incrementa uma
  geração por monitor; uma execução que termina com geração diferente é
  descartada integralmente (sem histórico, sem estado). Monitores excluídos
  não são ressuscitados pelo store.
- **Reinício**: configs, estados, `nextRunAt` e histórico ficam no disco;
  `nextRunAt` vencido gera exatamente uma execução ao reiniciar.
- **Intervalos perdidos**: coalescidos — no máximo uma execução por monitor
  por tick; `nextRunAt` é fixed-delay a partir do fim da execução, sem
  catch-up em rajada.
- **Encerramento gracioso**: shutdown hook (`HttpTool`) cancela o tick,
  aguarda até 30s as execuções em voo e então interrompe o pool.
- **Segredos**: o histórico nunca guarda corpos, headers ou tokens — apenas
  status, latência, outcome, detalhe de validação e erro sanitizado
  (`MonitorDomain.sanitizeError`, incluindo os valores literais de headers
  sensíveis da requisição).
- **Retenção**: `retentionDays` (padrão 7, 1–90), aplicada ao gravar cada
  execução e periodicamente no tick.

## Decisões sobre comportamentos não especificados

- Pausa durante execução: o resultado é descartado; o monitor permanece
  `PAUSED`. Execução manual em monitor pausado é recusada (409).
- Edição durante execução: a execução em voo usa a configuração carregada no
  início; seu resultado é descartado e o monitor é reprogramado para rodar
  em seguida com a nova configuração.
- Requisição removida da collection: executa como `FAILURE` com status 0 e
  erro "Requisição não encontrada na collection." (sem segredos).
- `expectedStatuses` aceita lista (ex.: 200, 201); `expectedStatus` singular
  é aceito como alias na API.
- Validação JSON compara a forma string do valor escalar no path
  (`JsonPath`); campo ausente, corpo não-JSON ou valor não-escalar falham.
- Sem histórico: disponibilidade/média/P95 são `null` e a UI mostra "—".
- `enabled=false` (via edição) equivale a pausar.

## Análise de concorrência (cenário: execução de 25s com edição, pausa, resume e exclusão)

Reproduzido deterministicamente em `MonitorManagerConcurrencyTest` (latches, sem `sleep`
para sincronização; o único `await` com timeout usado é para asserções negativas
"nada acontece", como "nenhum 5º monitor entra"). Bugs encontrados e corrigidos:

- **Escrita obsoleta após conclusão.** A checagem de geração antes de `recordRun`
  acontecia fora de qualquer trava, então uma edição/pausa entre a checagem e a
  escrita podia ser sobrescrita pelo resultado antigo. Agora mutações e a escrita
  final de `recordRun` são serializadas pela trava do *slot* do monitor, com
  rechecagem de `valid`/geração dentro da trava.
- **Exclusão "ressuscitada" por pausa/edição concorrente.** `pause`/`update` liam
  o monitor antes da exclusão e gravavam depois, recriando o arquivo. Agora
  `pause`/`resume`/`update`/`delete` verificam existência sob a trava do slot e
  `delete` invalida o slot; operações sobre slot inválido são no-ops.
- **Vazamento de permissão ao trocar `maxConcurrency` durante requisição.**
  `saveSettings` substituía o `Semaphore`, mas execuções em voo liberavam a
  instância nova (ou a antiga era descartada com permissões presas). A execução
  captura a instância adquirida localmente e libera sempre ela.
- **`start()` ignorava configurações persistidas.** O tick e o limite global
  partiam dos padrões (1s/4) mesmo com `maxConcurrency=1` salvo. `start()` agora
  lê as configurações persistidas.
- **Exceções do executor vaziavam segredos.** Mensagens de exceção de build/send
  e de exceções do handler eram gravadas sem sanitização; agora passam por
  `sanitizeError` com os valores sensíveis extraídos da requisição.
- **Dois `MonitorStore` sobre o mesmo arquivo podiam corromper o arquivo.**
  Trava agora é compartilhada por caminho absoluto normalizado (mapa estático)
  e o arquivo temporário é único por UUID, como no `CollectionStore`.

Garantias resultantes, todas testadas: sem sobreposição por monitor (inclusive
manual), limite global respeitado mesmo com 100 monitores, resultado de execução
obsoleta descartado após edição/pausa/exclusão, recriação com o mesmo id não
herda histórico de execução anterior, e `stop()` espera ticker/workers e invalida
execuções em voo.
