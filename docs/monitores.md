# Monitores de disponibilidade HTTP

Agendador no backend (`MonitorScheduler`), independente do navegador. A requisição
monitorada é uma referência (`request_id`) ao item da collection `http_client_collection`
da empresa: edições na collection passam a valer na próxima execução, e variáveis
`{{...}}` são interpoladas com a precedência collection < ambiente ativo/selecionado < item.

## Decisões

- **Intervalos perdidos**: no máximo uma execução por polling (1 s) e por monitor;
  atrasos/restart geram no máximo uma execução compensatória, nunca uma rajada.
  `nextRunAt = lastRunAt + interval`; monitor sem execução é devido imediatamente.
- **Alterações durante execução**: criar/editar/pausar/retomar incrementam `generation`.
  A conclusão só grava estado/histórico se a geração ainda for a atual; caso contrário
  o resultado é descartado (sem sobrescrever estado nem deixar órfãos).
- **Sem histórico**: estatísticas retornam 0/"sem histórico"; a UI mostra a mensagem.
- **Latência acima do limite** (status e JSON ok) => DEGRADED, sem contar como falha
  consecutiva; status/JSON/erro de transporte => falha consecutiva; ao atingir o
  limiar => DOWN; sucesso limpa o contador.
- **Execução manual** usa o mesmo claim por monitor: 409 se já houver execução.
  Concorrência global: `PONTO_MONITOR_MAX_CONCURRENT` (padrão 4, 1–32).
  Retenção: `PONTO_MONITOR_RETENTION_DAYS` (padrão 30, 1–365), poda horária.
- **Segredos**: o histórico guarda só status, latência, validação e erro sanitizado
  (`SecretSanitizer`). Headers sensíveis nunca são persistidos/logados. Auth OAuth2,
  AWS SigV4, mTLS e proxy do cliente local não são reproduzidos no backend (dependem
  do keychain local); bearer/basic/apiKey são suportados.
- **Corpo e timeout**: o deadline cobre headers + corpo (`sendAsync(...).get(timeout)`);
  um corpo lento não segura o worker além do prazo. Respostas acima de 1 MiB são
  truncadas: a execução não falha por isso, mas a validação JSON é pulada
  (`validation_skipped`).
- **Encerramento gracioso**: `stop()` encerra o polling, aguarda até 10 s pelas
  execuções em voo e força shutdown após o prazo. A interrupção é cancelamento,
  não falha: a execução interrompida não é gravada no histórico nem altera a saúde
  do monitor; tarefas já enfileiradas não disparam após `stop()`; o `HttpClient`
  é fechado junto com o wiring.
- Validado contra PostgreSQL real: `MonitorStoreTest` (CRUD, `recordRun`, geração
  obsoleta, pausa/retomada, delete em cascata) e `MigrationsTest` (cadeia até v17).

## Revisão de concorrência (cenário intervalo 5 s / timeout 30 s, 100 monitores)

- **Snapshot obsoleto na fila**: o worker re-busca o monitor ao iniciar; pausa,
  exclusão ou edição durante a espera na fila impede a requisição com a URL antiga.
  Execução manual também é revalidada (PAUSED rejeitado).
- **`recordRun` atômico**: `SELECT ... FOR UPDATE` serializa contra
  update/pause/delete; o histórico só é gravado junto com a atualização de estado
  (antes, uma pausa entre a checagem e o UPDATE deixava histórico órfão).
- **Claim vazado**: `RejectedExecutionException` ao submeter após shutdown libera
  o claim por monitor em vez de propagar exceção e travar o monitor.
- **Listagem em lote**: `GET /api/monitors` busca o histórico de todos os monitores
  em uma única query (`row_number() OVER (PARTITION BY monitor_id)`), sem N+1.
- **Wiring sincronizado**: `start()`/`stop()` de `MonitorWiring` são sincronizados
  (chamadas concorrentes de `start()` criam um único scheduler); execução manual
  com o agendador inativo responde 409 próprio em vez de "já em andamento".
- Testes: `MonitorRaceTest` (latches, sem sleeps), `MonitorExecutionServiceTest`,
  `MonitorWiringTest` e `MonitorStoreRaceTest`
  (PostgreSQL real, invariante `recordRun==false ⇒ sem histórico`).
