# Associar chamado (ticket) a cartão kanban no bloqueio

## Contexto

Hoje, ao bloquear um cartão no kanban (`BlockKanbanCardInteractor.block` → `KanbanStore.blockCard`), não é criado nem associado nenhum chamado. O usuário quer que "assim que for bloqueado" um chamado seja associado à tarefa.

Decisões do usuário:
- O **motivo do bloqueio é selecionado pelo usuário** entre tipos, incluindo um tipo novo "chamado". Nem todo bloqueio é por chamado: a UI de vínculo de chamado só aparece quando o tipo selecionado é "chamado".
- No bloqueio "por chamado", **associar só se já existir**: listar chamados abertos (não resolvido/fechado) e deixar o usuário escolher um para vincular ao cartão, ou criar um novo na hora.
- Chamado novo: **status `aberto`**, código/título/URL digitados pelo usuário.
- **Unblock não faz nada automático**: o chamado permanece vinculado e é fechado manualmente depois.

## Estrutura atual (descoberta)

- `KanbanCard`: `blocks: List<KanbanBlock>`; `blocked()` = existe block aberto (`cleared` vazio).
- `KanbanStore.blockCard(id, kind, reason)`: exige `kind`+`reason`, insere em `kanban_block`; cartão em coluna "Feito" e cartão já bloqueado são rejeitados.
- `SupportTicket`: `id, code, title, url, status, system, openedAt, notes, noteId, kanbanCardId, kanbanCardTitle, revision`. Link com cartão já existe (`kanban_card_id`).
- Endpoints existentes (`SupportTicketRoutes`):
  - `GET /api/tickets` (params `q`, `status`, `system`; retorna `{tickets, systems, counts}`)
  - `POST /api/tickets` (cria; aceita `kanbanCardId`)
  - `PUT /api/tickets/{id}` (atualiza; exige `revision`)
- Frontend: `web/src/pages/Kanban.tsx` — `BlockPanel` com seletor de tipo + textarea + botão "Bloquear" (chama `api.blockKanbanCard`). `web/src/pages/Tickets.tsx` tem o fluxo de link com cartão manual (campo `kanbanCardId`).
- `api.createTicket({code,title,url,status,system,openedAt,notes,noteId,kanbanCardId})`; `api.updateTicket(id, {..., kanbanCardId, revision})` já existem em `web/src/api.ts`.

## Abordagem

Sem mudanças de backend: reutilizar os endpoints existentes via `web/src/pages/Kanban.tsx`.

Fluxo (no painel do cartão, antes de bloquear):
0. Usuário escolhe o **motivo do bloqueio**: Dependência / Aguardando cliente / Impedimento técnico / Falta de informação / Outro / **Chamado** (novo tipo).
1. Só quando o motivo é **"Chamado"**, aparece a UI de vínculo: usuário escolhe **linkar chamado existente** (lista de chamados abertos — aberto/em andamento/aguardando — via `GET /api/tickets`) **ou** **criar novo** (código, título, URL, sistema).
2. Ao clicar em "Bloquear":
   a. `POST /api/kanban/cards/{id}/block` (bloqueia; se falhar, nada é linkado).
   b. Depois, vincula: novo → `POST /api/tickets` com `kanbanCardId`; existente → `PUT /api/tickets/{id}` com `kanbanCardId` (revision atual).
   c. Se o passo (b) falhar, mostra erro — o cartão fica bloqueado e dá para refazer o vínculo pelo painel do cartão. (Só aplica ao tipo "Chamado".)
3. **Cartão bloqueado**: painel mostra "Chamados vinculados" com atalho para a página de Tickets e botão para linkar outro chamado (fallback do passo (c)).
4. **Unblock**: sem alteração; vínculo persiste.

## Files to modify

- `src/main/java/ponto/domain/model/KanbanBlockKind.java` — novo enum value `CHAMADO("chamado", "Chamado")`.
- `web/src/types.ts` — adicionar `{ id: "chamado", label: "Chamado" }` em `KANBAN_BLOCK_KINDS`.
- `web/src/pages/Kanban.tsx` — novo tipo "Chamado" no seletor de motivo; formulário de vínculo de chamado no `BlockPanel` (condicional ao tipo); seção "Chamados vinculados" no painel do cartão.
- `web/src/api.ts` — reaproveitar `tickets(params)`/`createTicket`/`updateTicket` (filtro de abertos cliente-side).
- Testes e2e/unitários impactados (`web/e2e/ponto.spec.ts`, `web/test/kanbanCache.test.ts`).

## Reuse

- `api.tickets()`, `api.createTicket()`, `api.updateTicket()` (`web/src/api.ts`)
- `api.blockKanbanCard()` / `api.unblockKanbanCard()`
- `BlockPanel` em `web/src/pages/Kanban.tsx`
- Padrões de estado do componente `KanbanPage` (busy, err, setBoard)

## Steps

- [x] Backend: adicionar `CHAMADO` ao `KanbanBlockKind`; Frontend: adicionar em `KANBAN_BLOCK_KINDS`
- [x] Buscar chamados abertos ao abrir o painel de bloqueio com tipo "Chamado" (ou sob demanda)
- [x] Adicionar UI de vínculo: select de chamados existentes (abertos) + opção de criar novo (código/título/URL/sistema, status aberto)
- [x] Implementar `blockCard()` com a sequência block → link
- [x] Seção "Chamados vinculados" no painel do cartão (listar + linkar outro + link para Tickets)
- [x] Estados de loading/erro; invalidar board/tickets
- [x] Ajustar/atualizar testes e2e/unitários se existirem

## Verificação

- Bloquear com motivo diferente de "Chamado" → UI de chamado não aparece; bloqueia, nada linkado (comportamento atual).
- Bloquear com motivo "Chamado" sem escolher/criar chamado → bloqueia, nada linkado.
- Bloquear com chamado existente selecionado → cartão bloqueado + chamado vira vinculado ao cartão (aparece na página de Tickets com `Kanban: <título>`).
- Bloquear criando chamado novo → chamado criado com status aberto, linkado ao cartão.
- Erro no link após bloquear → erro exibido; painel do cartão permite linkar depois.
- Desbloquear → chamado permanece vinculado.
