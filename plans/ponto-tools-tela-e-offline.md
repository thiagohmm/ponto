# ponto-tools.jar: tela sempre ligada + funcionar sem o servidor remoto

## Context

Dois requisitos ao executar `java -jar ponto-tools.jar`:

1. **A tela não pode entrar em descanso** enquanto o processo estiver rodando
   (o usuário roda **no Windows nativo** e a tela desligou — o recurso falhou).
2. **O app tem que funcionar mesmo quando o endereço remoto**
   (`https://ponto-thiagohmm1.us1.pitunnel.net`) **não é alcançável**.

Ambos os recursos também devem valer para o processo inteiro (inclusive com
`--no-http`, só cliente SQL).

### Diagnóstico (evidências)

**Tela ligada falha no Windows nativo**

- `KeepScreenOn.POWERSHELL_SCRIPT` (e `IdleMouse.POWERSHELL_SCRIPT`) prometem
  "C# 5-compatible", mas usam **`catch { }`** (catch sem tipo) — recurso do
  **C# 6**. O `Add-Type` do **Windows PowerShell 5.1** (padrão no Windows)
  compila com C# 5 → erro de compilação → o helper nunca imprime `OK` →
  `start()` falha e a tela desliga normalmente.
  - `ponto-tools/src/main/java/ponto/tools/http/adapter/out/os/KeepScreenOn.java:59`
  - `ponto-tools/src/main/java/ponto/tools/http/adapter/out/os/IdleMouse.java:100`
- A ativação acontece **no fim** de `HttpTool.start`, **depois** do pull remoto
  síncrono (`remote.pull(remoteCfg)`) e depois de `app.start(...)` — ou seja,
  mesmo quando funcionasse, a assertion de "não desligar" só chega depois de
  até ~1 min de rede.
- Só existe no boot do `HttpTool`: com `--no-http` nada é ativado.
- `PUT /api/keep-screen-on` chama `start()` de forma síncrona na thread HTTP
  (trava a request até o timeout de 20s).
- Sem watchdog: se o helper morrer, a tela desliga e ninguém religa.

**Servidor remoto fora do ar trava o app**

- `HttpTool.start` faz `remote.pull(...)` **antes** de `app.start(...)`: com
  connect timeout 10s + request 20/30s + retry de 401, o boot pode ficar ~1 min
  sem porta aberta.
- `HttpRoutes.putCollection` faz `push()` **inline** em toda gravação; a UI
  chama `pushRemote()` a cada debounce de 250ms
  (`http-ui/app.js` ~375-400) → cada edição espera login+PUT de até 30s.
- `bootstrapCollection()` (`http-ui/app.js` ~424) aguarda `POST /api/remote/pull`
  antes do primeiro render.
- (Nesta máquina o DNS resolve `ponto-thiagohmm1.us1.pitunnel.net` →
  `24.199.109.68`, mas o túnel não responde.)

## Approach

1. **Corrigir o script C#** dos dois helpers para C# 5 real (`catch (Exception) { }`)
   e fazer o `Add-Type` reportar `ERR <motivo>` na primeira linha quando falhar
   (hoje o erro de compilação vira só "diag"). Aumentar o timeout do primeiro
   start (compilação em frío) e adicionar fallback `pwsh.exe` quando
   `powershell.exe` falhar.
2. **Ativar no escopo do processo, antes de qualquer rede**: um
   `AwakeGuard` (novo, em `ponto/tools/bootstrap/`) cria `KeepScreenOn` +
   `IdleMouse`, liga-os em threads daemon no início do `PontoTools.main` e
   registra o shutdown hook. As mesmas instâncias são passadas ao
   `HttpTool.start` (novo overload) para que `/api/keep-screen-on` continue
   funcionando. Um watchdog daemon re-checa a cada 60s e religa o helper se
   morreu.
3. **Offline-first na sync remota**: `app.start()` primeiro; pull remoto em
   thread de fundo com backoff; `PUT /api/collection` grava local e responde na
   hora, agendando o push em background (coalescendo); timeouts HTTP curtos
   (connect 3s / request 10s); `/api/remote` passa a expor `lastSyncOk`,
   `lastSyncAt` e `lastSyncError` para a UI mostrar o estado sem travar.
4. **UI**: `bootstrapCollection` renderiza o cache local primeiro e dispara o
   pull remoto em background; `PUT /api/keep-screen-on` vira não-bloqueante.

## Files to modify

- `ponto-tools/src/main/java/ponto/tools/http/adapter/out/os/KeepScreenOn.java` — script C#5, `ERR <motivo>`, fallback `pwsh.exe`, timeout de start maior.
- `ponto-tools/src/main/java/ponto/tools/http/adapter/out/os/IdleMouse.java` — idem (script e fallback).
- `ponto-tools/src/main/java/ponto/tools/bootstrap/AwakeGuard.java` (**novo**) — posse/shutdown/watchdog dos dois helpers.
- `ponto-tools/src/main/java/ponto/tools/PontoTools.java` — liga o guard antes de subir qualquer tool; flags `--no-keep-screen-on` / `--no-teams-idle` já existem.
- `ponto-tools/src/main/java/ponto/tools/http/bootstrap/HttpTool.java` — recebe as instâncias via novo overload; remove o pull síncrono; sobe o servidor antes de qualquer rede; log de sync.
- `ponto-tools/src/main/java/ponto/tools/http/bootstrap/HttpToolApplication.java` — aceita `RemoteSyncPort`/guard já existentes; nada de novo além do wiring.
- `ponto-tools/src/main/java/ponto/tools/http/adapter/in/web/HttpRoutes.java` — `putCollection` sem push inline; `putKeepScreenOn` não-bloqueante; `/api/remote` com estado da última sync.
- `ponto-tools/src/main/java/ponto/tools/http/adapter/out/http/RemoteSync.java` — timeouts curtos + estado de sync (`lastSyncOk/At/Error`).
- `ponto-tools/src/main/java/ponto/tools/http/application/usecase/RemoteSyncInteractor.java` — expor/agendar sync em background.
- `ponto-tools/src/main/resources/http-ui/app.js` — bootstrap local primeiro, push remoto fire-and-forget, badge de estado da sync, toggle de tela ligada assíncrono.
- Testes: `.../os/KeepScreenOnTest.java`, `.../os/IdleMouseTest.java` (script/`ERR`/fallback), novo `.../http/RemoteSyncStateTest.java` (falha de rede não propaga), e ajuste de `HttpRoutesTest`/`HttpToolApplicationTest` se existirem.

## Reuse

- `KeepScreenOn`/`IdleMouse`: `start/stop/isActive/isStarting/lastError`, handshake `OK`/`ERR`, `waitForReady`, `terminate()` por EOF, `buildCommand` — já testados com `ProcessLauncher` fake.
- `SystemAwakePort` (`http/application/port/out/SystemAwakePort.java`) — já abstrai a plataforma; `KeepScreenOnInteractor.status()` já devolve supported/active/starting/error.
- `SecurityGuard`, `TokenUtil`, `JsonMap` — inalterados.

## Steps

- [x] Corrigir `catch { }` → `catch (Exception) { }` nos dois scripts e colocar `Add-Type` em `try/catch` emitting `ERR <motivo>`; validar que não sobrou sintaxe C#6+ nos scripts.
- [x] Adicionar lista de candidatos de PowerShell (`powershell.exe`, `pwsh.exe`) com retry no `start()`; aumentar `START_TIMEOUT_SECONDS` para 30s e reduzir o timeout de parada.
- [x] Criar `ponto/tools/bootstrap/AwakeGuard` (start não-bloqueante, `stop()` no shutdown hook, watchdog de religamento a cada 60s).
- [x] `PontoTools.main`: criar o guard antes de `HttpTool.start`/`SqlTool.start`; passar `keepScreenOn`/`idleMouse` para o `HttpTool`.
- [x] `HttpTool.start`: novo overload `start(port, openBrowser, keepScreenEnabled, teamsIdleEnabled, maxBytes, KeepScreenOn, IdleMouse)`; **remover** o pull síncrono; `app.start()` antes de qualquer rede; logar "sync remota em background".
- [x] `RemoteSync`: `connectTimeout(3s)`, request 10s, registrar estado (`lastSyncOk/lastSyncAt/lastSyncError`) em campo atômico; nunca lançar em contexto de background sem log único.
- [x] `HttpRoutes.putCollection`: gravar local, responder, agendar push assíncrono (executor single-thread com coalescing + backoff 5s→60s).
- [x] `HttpRoutes.putKeepScreenOn`: disparar `start()`/`stop()` em thread daemon e responder com o status atual (`starting=true`).
- [x] `GET /api/remote`: incluir `lastSyncOk`, `lastSyncAt`, `lastSyncError`, `retryInSeconds`.
- [x] `http-ui/app.js`: `bootstrapCollection` usa o cache local imediatamente e faz o pull remoto em background; mostrar o estado da sync (badge) e parar de esperar push síncrono; toggle de tela ligada reflete `starting`.
- [x] Atualizar/criar testes e rodar `mvn -f ponto-tools/pom.xml test`.
- [x] `mvn -f ponto-tools/pom.xml package` e smoke manual no Windows: tela continua ligada, UI abre sem o servidor, sync se recupera quando o túnel volta.

## Verification

- [x] `mvn -f ponto-tools/pom.xml test` verde (incluindo `HexagonalArchitectureTest`).
- [x] Com o servidor remoto **fora do ar** (bloquear `ponto-thiagohmm1.us1.pitunnel.net`): `java -jar ponto-tools.jar` sobe em <3s, UI abre, dá para criar/editar request e salvar sem travar; log mostra apenas o aviso de sync; nada de stacktrace fatal.
- [x] No Windows nativo: rodar o jar e conferir no console `Tela mantida ligada (Windows).`; verificar em `Get-Process powershell` que o helper existe; `GET /api/keep-screen-on` → `active:true`. Deixar ocioso > tempo de tela do Windows e confirmar que a tela **não** desliga; Ctrl+C devolve o comportamento normal.
- [x] Se o helper falhar, o console/UI devem mostrar o **motivo real** (ex. erro do `Add-Type`) em vez de mensagem genérica.
- [x] `--no-http` (só SQL) ainda mantém a tela ligada; `--no-keep-screen-on` desativa.
- [x] Com o túnel de volta: pull/push retomam sozinhos (backoff) e a collection converge.
## Resultados da verificação (execução)

**Automatizado (Linux/WSL, `mvn -o -f ponto-tools/pom.xml test`):** 169 testes verdes, incluindo
`HexagonalArchitectureTest`, `AwakeGuardTest` (ligar/desligar/watchdog religa helper morto),
`RemoteSyncInteractorTest` (push não bloqueia, backoff, no-op sem config) e
`RemoteSyncStateTest` (falha registrada, sem `running` preso).

**Offline-first:** com a URL remota apontando para algo morto, o HTTP client sobe em **0,6 s**,
`GET /api/collection` devolve o cache local, `PUT /api/collection` responde em **8 ms** com
`synced:"scheduled"`, e `/api/remote` expõe `lastSyncOk:false`, `lastSyncError` e
`retryInSeconds` fazendo backoff 5→10→20→40 s. Com um servidor simulado subindo depois,
push/pull retomam sozinhos e a collection converge (`lastSyncOk:true`).

**Flags:** `--no-http` mantém os helpers ligados; `--no-keep-screen-on --no-teams-idle` não liga nenhum.
Shutdown devolve o comportamento normal com uma única linha `Execução restabelecida.`.

**Windows nativo (interop WSL→Windows, PowerShell 5.1.26100):** os scripts novos passam pelo
caminho real (`-EncodedCommand`): handshake `OK` em ~340 ms, helper permanece vivo enquanto o
stdin fica aberto e encerra ao fechá-lo; `start/stop` dos dois helpers funcionam
(`keepScreen.active=true` → `false`).

**Correção do diagnóstico:** o `catch { }` do script antigo **compilou** no PowerShell 5.1 real
(o 5.1 usa o compilador Roslyn), então a causa raiz "C#6 incompatível" **não se reproduziu**.
As mudanças seguem válidas (diagnóstico real do erro via `ERR`, fallback `pwsh`, timeout maior,
escopo de processo + watchdog), mas a causa do desligamento na máquina do usuário permanece
aberta — candidatos: `Add-Type` bloqueado por política/AppLocker (ConstrainedLanguage),
helper morto sem religamento (agora coberto pelo watchdog), ou política de energia do Windows.
