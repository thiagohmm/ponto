# ponto-http: Teams disponível quando inativo (2 min)

## Context

O usuário quer que o `ponto-http.jar` mantenha seu Microsoft Teams
**sempre disponível** quando ele não movimentar o mouse por 2 minutos.
Implementação pedida: ao atingir **2 min de idle**, o mouse é **mexido por 3
segundos** (sem cliques — apenas movimentos) para manter a estação ativa, e o
cursor volta à posição original ao fim. O cursor jiggler repete a cada ~2 min
enquanto o mouse ficar parado, até o app fechar (Ctrl+C/fechamento do processo).

O app já mantém a tela ligada o tempo todo via `KeepScreenOn`
(`SetThreadExecutionState`). Esta função é **adicional** e entra apenas após
os 2 minutos de idle.

## Reuse (existing)

- `http-tool/src/main/java/ponto/http/KeepScreenOn.java` — padrão testado:
  helper `powershell.exe` hidden via `-EncodedCommand`, C# 5-compatible,
  handshake `OK`/`ERR` na primeira linha de saída, `terminate()` por EOF do
  stdin + destroyForcibly como fallback.
- `http-tool/src/main/java/ponto/http/HttpTool.java` — parsing de flags CLI
  (`--no-keep-screen-on`), thread daemon de init, shutdown hook, `--help`.
- `http-tool/src/main/java/ponto/http/Wsl.java` — `isWsl()`,
  `resolvePowerShell`-style path resolution (C:\Windows\System32\WindowsPowerShell\v1.0\powershell.exe).
- `http-tool/src/test/java/ponto/http/KeepScreenOnTest.java` — harness de teste
  (fake ProcessLauncher, FakeProcess com stdin fechável, ready handshake).

## Approach

Nova classe `http-tool/src/main/java/ponto/http/IdleMouse.java`:

- Constrói comando do helper PowerShell análogo ao `KeepScreenOn.buildCommand`
  (`-NoProfile -NonInteractive -WindowStyle Hidden -EncodedCommand <UTF16LE b64>`).
- C# 5-compatible script, executado como processo irmão do Windows (WSL2 ou
  nativo Windows):
  1. Loop infinito (dormindo 5s entre verificações).
  2. `GetLastInputInfo(&plii)` → `idleMs = GetTickCount() - plii.LastTime`.
  3. Se `idleMs >= 120_000`:
     a. `GetCursorPos(&pt)` → posição original.
     b. Por 3 segundos (~4 movimentos a cada 750ms, ou contínuo a cada 200ms):
        `SendInput` com `MOUSEEVENTF_MOVE | MOUSEEVENTF_ABSOLUTE` para mudar o
        cursor para `(pt.x ± dx, pt.y ± dy)` (deltas pequenos aleatórios, ex.
        ±8px), **sem** flags de clique.
     c. `SendInput`/`SetCursorPos` restaura a posição original.
  4. Fim do loop: EOF do stdin (ou interrupção) encerra limpo.
- Java: `isSupported()` (PowerShell presente), `isActive()`, `isStarting()`,
  `lastError()`, `start()` (idempotente, handshake `OK`), `stop()` (EOF do
  stdin). Reusa `waitForReady`, `terminate`, `resolvePowerShell` (extraídas ou
  duplicadas de KeepScreenOn — preferir refactor compartilhado mínimo).
- `HttpTool.main`: nova flag CLI `--no-teams-idle` (desativa; default ligado),
  thread daemon `teams-idle-init` (análoga à `keep-screen-on-init`), shutdown
  hook chama `stop()`, log de boot ("Mouse idle: mantém Teams ativo a cada
  2 min de inatividade."), atualiza `--help`.
- **CLI only, sem checkbox** (conforme resposta do usuário).

Decisões:
- Timeout fixo **120s** (2 min), não configuravel via CLI por enquanto.
- Manter o `KeepScreenOn` como está (não remover nem fazer overlap).
- Somente Windows/WSL2 (mesmo guard de `resolvePowerShell`); Linux puro não
  funciona (log informativo + no-op, como KeepScreenOn).

## Steps

- [x] Step 1 — `IdleMouse.java`: C# script + comando + handshake + `stop()`
- [x] Step 2 — Wiring em `HttpTool.java`: `--no-teams-idle`, thread daemon,
  shutdown hook, `--help`
- [x] Step 3 — Testes: `IdleMouseTest.java` (mirror KeepScreenOnTest:
  não suportado → false; comando contém -EncodedCommand; idempotente;
  ERR → false com lastError; stop → stdin fechado)
- [x] Step 4 — `mvn -B -f http-tool/pom.xml test` (todos passam)
- [ ] Step 5 — Verificação manual no app real: parar o mouse por 2 min,
  cursor se move por 3s e volta; sem cliques; repete a cada ~2 min; `--no-teams-idle`
  desativa; Ctrl+C limpa

## Files to modify

- NEW: `http-tool/src/main/java/ponto/http/IdleMouse.java`
- NEW: `http-tool/src/test/java/ponto/http/IdleMouseTest.java`
- EDIT: `http-tool/src/main/java/ponto/http/HttpTool.java` (flag + thread + shutdown + help)

## Verification

- `cd http-tool && mvn -B test` → 100% (novos testes + existentes)
- Rodar `java -jar ponto-http.jar` (WSL), parar o mouse por 2 min → cursor se
  move por 3s e volta à posição original, sem cliques; repete a cada ~2 min;
  `--no-teams-idle` desativa; Ctrl+C interrompe o helper limpo
