# Plano: corrigir teste de backup/restore + corrida e reabertura no Ctrl+K

## Context

O pipeline do GitHub Actions falha de forma determinística em todos os runs:

```
IntegrityTest.backupProducesRestorablePgDump
  restoreDump:191 expected: <0> but was: <1>
```

### Causa raiz (confirmada com logs reais do CI + reprodução local)

1. O runner `ubuntu-latest` agora é **Ubuntu 26.04**, com **PostgreSQL 18**
   pré-instalado (clientes `pg_dump`/`pg_restore` v18). O passo do workflow
   `sudo apt-get install -y postgresql-client` instala apenas o **metapacote**
   (deb `all`, 15 kB) — nenhum binário novo.
2. O serviço de teste é `postgres:16-alpine` (servidor v16).
3. `pg_dump` v18 grava no archive custom `SET transaction_timeout = 0` (GUC
   do PG17+). Ao restaurar com `pg_restore` v18 contra o servidor v16:
   `ERROR: unrecognized configuration parameter "transaction_timeout"` →
   **exit code 1**, mesmo com todos os dados restaurados corretamente.
   Reproduzido localmente com contêineres descartáveis: cliente 18 →
   servidor 16 dá exit=1 e esse único erro; versões alinhadas passam.
4. Com o restore "falhando", o código cai no fallback `docker cp`/`docker exec
   ponto-test-pg` — que **não existe no runner do GitHub** (o CI usa service
   container). O `docker cp` retorna 1 e o `assertEquals` da linha 191 falha.
   A saída do `pg_restore` nunca aparece porque `redirectErrorStream(true)`
   despeja tudo num pipe que ninguém lê.

Complementares:
- `Db.backup()` (pg_dump) funciona; o problema é só no restore.
- O fallback docker só faz sentido quando o `TestDb` sobe o container local
  `ponto-test-pg`; com `PONTO_TEST_PG` definido (CI) ele nunca pode funcionar.
- `TestDb.restoreDump()` (test/ponto/TestDb.java:82) tem a mesma lógica
  frágil (mesmo fallback, saída invisível) e hoje não tem chamadores — a
  lógica duplicada em `IntegrityTest` deve ser consolidada nele.
- Risco latente: pipes de stdout/stderr não consumidos podem travar se a
  saída do processo exceder o buffer do SO.

### Problemas do Ctrl+K (front-end)

1. **HTTP/SQL não abrem o item** — `onSelect` em `useGlobalSearch.ts` mostra
   apenas "disponível no cliente local" para `connection`/`http`/`snippet`.
   **Decisão: fora de escopo nesta rodada** (exigiria deep links no
   ponto-tools/web-sql).
2. **Corrida no loadStable (alta)** — `setQuery` captura `stale` no momento
   da digitação; digitando antes de `loadStable()` terminar, as fontes locais
   (connections/http/snippets) ficam ausentes até digitar de novo. Não há
   recomputação quando `stale` chega.
3. **Reabertura de documento** — `Documentos.tsx` usa `seenDoc` (Set) e
   impede reabrir o mesmo `?doc=<id>` enquanto o componente está montado.
   **Decisão: limpar o parâmetro `doc` da URL após abrir** (navigate replace).

## Approach

### 1. Teste de backup/restore — helper resiliente (ubuntu-latest mantido)

- **Consolidar em `TestDb.restoreDump()`** e fazer `IntegrityTest` reusá-la
  (remover os helpers privados duplicados do teste).
- **Capturar a saída** de `pg_dump`/`pg_restore` (ler os pipes — nunca
  `redirectErrorStream` sem consumo) e **incluir a saída na mensagem de
  falha**; falhar sempre com diagnóstico visível.
- **Tolerar apenas o erro benigno conhecido** de dump v18 → restore v16
  (`unrecognized configuration parameter "transaction_timeout"`): se o exit
  code != 0 e a saída contiver *somente* esse erro, seguir em frente (o
  teste valida a pós-condição de qualquer forma: 1 nota com corpo
  "confirmado"); qualquer outro erro → falha com a saída.
- **Fallback docker condicionado**: só quando o `TestDb` é o dono do
  container (sem `PONTO_TEST_PG` definido e container `ponto-test-pg`
  existente); com `PONTO_TEST_PG` (CI), usar somente o cliente do host e
  falhar com saída se não houver binário.
- Nenhuma mudança em `.github/workflows/verify.yml` nem em `Db.java`.

### 2. Corrida da busca global (`web/src/ui/useGlobalSearch.ts`)

- Manter a query atual em ref e **recomputar os hits locais quando `stale`
  chega**: `useEffect` sobre `[stale]` que reexecuta `buildConnectionHits` /
  `buildHttpHits` / `buildSnippetHits` com a query vigente e mescla com os
  hits do servidor já recebidos. Digititar antes do carregamento terminar
  não perde mais resultados locais.

### 3. Reabertura de documentos (`web/src/pages/Documentos.tsx`)

- Remover o `Set seenDoc`; ao ver `?doc=<id>` e o doc existir na lista,
  abrir o preview e **remover o parâmetro da URL** com
  `navigate(..., { replace: true })` preservando o pathname. Reabrir o
  mesmo documento pelo Ctrl+K funciona sempre; F5 não reabre sozinho.

### 4. HTTP/SQL — fora de escopo

- `onSelect` continua mostrando "disponível no cliente local". Nada a mudar.

## Files to modify

- `test/ponto/TestDb.java` — `restoreDump` consolidada: saída capturada,
  tolerância ao erro benigno `transaction_timeout`, fallback docker
  condicionado à posse do container.
- `test/ponto/domain/model/IntegrityTest.java` — `backupProducesRestorablePgDump`
  reusa `TestDb.restoreDump`; helpers privados duplicados removidos.
- `web/src/ui/useGlobalSearch.ts` — recomputação de hits locais quando
  `stale` carrega (corrida do loadStable).
- `web/src/pages/Documentos.tsx` — deep link reabritivo + limpeza do
  parâmetro `doc`.
- `web/test/SearchOverlay.test.tsx` / `web/test/globalSearch.test.ts` —
  novos casos: corrida loadStable; reabertura de doc (há teste de Documentos?
  ajustar o existente se houver).

## Reuse

- `TestDb.restoreDump` / `TestDb.containerName` / `TestDb.baseUrl` /
  `TestDb.schemaOf` — consolidar em vez de duplicar em `IntegrityTest`.
- `Db.libpqUrl` / `Db.currentSchema` — já usados pelos helpers.
- `buildConnectionHits` / `buildHttpHits` / `buildSnippetHits`
  (`useGlobalSearch.ts`) — reutilizadas na recomputação pós-loadStable.
- `navigate` do react-router — já usado no hook e disponível em
  `Documentos.tsx` (importar `useNavigate`).

## Steps

- [ ] 1. Reescrever `TestDb.restoreDump`: captura de saída (ler pipes),
       whitelist do erro benigno `transaction_timeout`, fallback docker só
       com posse local do container; lançar exceção com a saída completa
       quando falhar.
- [ ] 2. `IntegrityTest.backupProducesRestorablePgDump`: usar
       `TestDb.restoreDump(TestDb.baseUrl(), dump)` e remover os helpers
       `restoreDump`/`backupWithFallback` duplicados (mantendo o fallback de
       backup apenas se ainda necessário — `db.backup` já tem fallback
       próprio para container; validar).
- [ ] 3. `mvn -q test -Dtest=IntegrityTest` local (container local
       `ponto-test-pg`) e validar também simulando `PONTO_TEST_PG`.
- [ ] 4. Corrigir a corrida em `useGlobalSearch.ts` + testes web
       (digitar antes de loadStable resolver → hits locais aparecem).
- [ ] 5. Corrigir a reabertura em `Documentos.tsx` (limpar `?doc` após
       abrir) + teste web de reabertura do mesmo doc.
- [ ] 6. `npm --prefix web test` + `mvn -B verify` locais; push e conferir
       o workflow Verify verde (incluindo smoke.sh, test_backup.py e e2e).

## Verification

- `mvn -q test -Dtest=IntegrityTest` local com Docker (fallback container)
  e com `PONTO_TEST_PG` apontando para um postgres descartável.
- Simulação do caso CI: cliente v18 restaurando dump v18 contra servidor 16
  deve passar tolerando só o `transaction_timeout`; um erro real (ex.: dump
  corrompido) deve falhar **com a saída do pg_restore na mensagem**.
- `npm --prefix web test` (novos testes de corrida e reabertura).
- Push → workflow Verify 100% verde.
- Manual: abrir Ctrl+K e digitar imediatamente (resultados locais presentes
  assim que carregam); selecionar um documento, voltar e selecionar o mesmo
  de novo pelo Ctrl+K (preview reabre).