# Arquivar chamados + exportar seleção para .txt

## Context
A página de chamados (`/chamados` → `web/src/pages/Tickets.tsx`) tem 5 status (`aberto`, `em_andamento`, `aguardando`, `resolvido`, `fechado`) e o chip "Todos" lista tudo — chamados encerrados ficam poluindo a lista, a busca global (Ctrl+K) e as contagens.

Pedido:
1. Função para **arquivar** chamados; arquivados só são acessíveis filtrando por "Arquivado".
2. Botão **Exportar** que grava os chamados **selecionados** num arquivo `.txt`.

## Decisões tomadas com o usuário
- Arquivado = **novo valor de status** `arquivado` (não coluna separada).
- **Qualquer status** pode ser arquivado (botão "Arquivar" em todos os cards).
- Exportação **no navegador** (Blob + `<a download>`, padrão já usado em `web/src/pages/Notes.tsx:524`) — sem endpoint novo.
- `.txt` = **um bloco por chamado** com todos os campos, blocos separados por linha em branco:
  ```
  === [INC-1234] Erro ao emitir NF ===
  Status: Resolvido
  Sistema: Jira
  Aberto em: 03/12/2026
  Link: https://jira.empresa.com/browse/INC-1234
  Nota: Erro de NF-e
  Kanban: Deploy v2
  Observações: Liberado pelo fiscal
  ```
  Campos vazios são omitidos; `Link:` sempre incluído.
- **Restaurar** volta o chamado para `aberto`, com confirmação (`useConfirm`).
- Arquivados ficam **invisíveis em tudo**: chip "Todos", contagens por status, busca global (Ctrl+K), lista de sistemas do filtro e ordenação padrão.

## Approach

### 1. Domínio — `SupportTicketStatus`
- Novo valor `ARQUIVADO("arquivado", "Arquivado", true)` (último da enum, para vir depois de todos nos `counts`).
- Atualizar a mensagem de erro de `fromCode`: `"...use aberto, em_andamento, aguardando, resolvido, fechado ou arquivado"`.
- Sem novo helper: `closed()` já é `true`.

### 2. Migração v14 — `Migrations.java`
- `VERSION` 13 → 14 e novo passo `if (version == 13) { ALTER TABLE support_ticket DROP CONSTRAINT IF EXISTS support_ticket_status_check; ALTER TABLE support_ticket ADD CONSTRAINT support_ticket_status_check CHECK (status IN ('aberto','em_andamento','aguardando','resolvido','fechado','arquivado')); UPDATE schema_migrations SET version = 14 }`.
- Atualizar também o `CHECK` dentro de `createSupportTickets` (instalações novas criam o schema na v14 já com `arquivado`).
- `ix_support_ticket_company (company_id, status, ...)` continua cobrindo o filtro por status.

### 3. Persistência — `SupportTicketsStore`
- `list(...)`: quando `status == null` acrescentar `AND t.status <> 'arquivado'`; quando `status == ARQUIVADO` o filtro normal já resolve. Isso exclui arquivados do "Todos", da contagem agregada e da busca global (que chama `list(needle, null, null)`).
- `listSystems()`: acrescentar `AND status <> 'arquivado'` (senão sistemas de chamados arquivados continuariam no select).
- `ORDER_BY`: inalterado (arquivados nunca chegam aqui sem filtro explícito).

### 4. HTTP — `SupportTicketRoutes`
- Nenhum endpoint novo: arquivar/restaurar usam o `PATCH /api/tickets/{id}/status` existente.
- `counts`: o laço em `SupportTicketStatus.values()` já cria a chave `arquivado`; `total` passa a excluir arquivados automaticamente (vem de `list(null,null,null)`).

### 5. Front — tipos e API
- `web/src/types.ts`: adicionar `"arquivado"` à union `SupportTicketStatus` e a `SUPPORT_TICKET_STATUSES` (`{ id: "arquivado", label: "Arquivado" }`).
- `web/src/api.ts`: sem mudança (o filtro e `updateTicketStatus` já aceitam qualquer status).

### 6. Front — exportação (novo módulo)
- `web/src/pages/ticketExport.ts`:
  - `buildTicketsTxt(tickets: SupportTicket[]): string` — puro, um bloco por chamado na ordem recebida; datas em `dd/mm/yyyy` (`openedAtBr` já existe no tipo).
  - `downloadTxt(filename: string, text: string): void` — `Blob(["\ufeff" + text], { type: "text/plain;charset=utf-8" })` + `URL.createObjectURL` + `<a download>` + `revokeObjectURL` (mesmo padrão de `Notes.tsx:524`; opcionalmente migrar o `Notes.tsx` para chamar `downloadTxt`).

### 7. Front — `web/src/pages/Tickets.tsx`
- Estado `selected: Set<number>` + helpers `toggleSelect(id)`, `toggleAllVisible()`, `clearSelection()`; limpar seleção após exportar e após arquivar/restaurar/excluir.
- Chip "Arquivado" já aparece de graça (derivado de `SUPPORT_TICKET_STATUSES`); nada de lógica extra, o filtro manda a `api.tickets({status})`.
- Checkbox no topo de cada `ticket-row` (`aria-label={`Selecionar ${t.title}`}`); barra de seleção aparece quando `selected.size > 0`: `"N selecionado(s)"`, `Selecionar todos / Limpar`, e **`Exportar (N)`**.
- Botão **"Arquivar"** (`onArchive(t)` → `api.updateTicketStatus(t.id, { status: "arquivado", revision: t.revision })` + `useConfirm`) em todas as linhas.
- Quando `statusFilter === "arquivado"` (ou `t.status === "arquivado"`): ações do card viram **Restaurar** (`onRestore` → status `aberto`, com confirmação) + Copiar link + Abrir ↗ + Excluir; o `<select>` de status rápido e o "Editar" são omitidos nesse modo para não reabrir um arquivado por engano.
- O formulário de criação/edição usa `SUPPORT_TICKET_STATUSES.filter(s => s.id !== "arquivado")` (constante local `formStatuses`) — arquivar/desarquivar é papel do botão, não do select.
- Vazio: se `statusFilter === "arquivado"` e a lista está vazia, mensagem "Nenhum chamado arquivado."
- `openEditForm` não é mais chamado para arquivados; também bloquear o atalho de busca global (`?ticket=<id>`) de abrir formulário se o chamado estiver arquivado (só selecionar/mostrar).

### 8. Estilos — `web/src/styles.css`
- `.ticket-chip-arquivado` e `.ticket-status-arquivado` (tom neutro/cinza, ao lado de `.ticket-status-resolvido/.ticket-status-fechado` em ~2981).
- `.ticket-row-archived` (opacidade/estilo discreto) e `.tickets-select-bar` (barra de seleção + checkbox + botão exportar).

## Files to modify
- `src/main/java/ponto/domain/model/SupportTicketStatus.java`
- `src/main/java/ponto/adapter/out/persistence/Migrations.java` (VERSION 13→14 + passo v13→v14 + CHECK de `createSupportTickets`)
- `src/main/java/ponto/adapter/out/persistence/SupportTicketsStore.java` (`list`, `listSystems`)
- `web/src/types.ts`
- `web/src/pages/ticketExport.ts` (novo)
- `web/src/pages/Tickets.tsx`
- `web/src/styles.css`
- `web/src/pages/Notes.tsx` (opcional: reaproveitar `downloadTxt`)
- `test/ponto/domain/model/SupportTicketsTest.java`

## Reuse
- `SupportTicketStatus.fromCode` / `fromFilter` — parsing e validação (arquivado entra de graça).
- `PATCH /api/tickets/{id}/status` + `api.updateTicketStatus` — arquivar/restaurar sem endpoint novo.
- `SupportTicketsStore.list(...)` / `ORDER_BY` — filtragem já parametrizada.
- `counts` em `SupportTicketRoutes.list` — laço sobre `values()` já emite a nova chave.
- Blob + `<a download>` de `web/src/pages/Notes.tsx:524`.
- `useConfirm` (`web/src/ui/Confirm`), `useGlobalSearch` (busca), `TestDb.open` + `PontoApplication` (testes).

## Steps
- [x] 1. `SupportTicketStatus`: adicionar `ARQUIVADO` + ajustar mensagem de `fromCode`.
- [x] 2. `Migrations`: `VERSION = 14`, passo `version == 13`, e CHECK de `createSupportTickets` com `arquivado`.
- [x] 3. `SupportTicketsStore.list`: excluir `arquivado` quando `status == null`; `listSystems`: excluir `arquivado`.
- [x] 4. Criar `web/src/pages/ticketExport.ts` (`buildTicketsTxt` + `downloadTxt`).
- [x] 5. `web/src/types.ts`: status `arquivado` + entrada em `SUPPORT_TICKET_STATUSES`.
- [x] 6. `Tickets.tsx`: seleção (checkbox, barra, selecionar todos/limpar) + botão Exportar.
- [x] 7. `Tickets.tsx`: botões Arquivar/Restaurar com `useConfirm`; esconder select de status/Editar no modo arquivado; `formStatuses` sem arquivado.
- [x] 8. `styles.css`: chip/status/linha arquivado + barra de seleção.
- [x] 9. Testes em `SupportTicketsTest`: arquivar some de `list(null,null,null)`, aparece com `ARQUIVADO`, `systems()` ignora arquivado, busca global não retorna arquivado, restaurar volta para `ABERTO`.

## Verification
- [x] `mvn -q test -Dtest=SupportTicketsTest`
- [x] `mvn -q test` (suite completa — garantir que a migração v14 não quebra `IntegrityTest`/`DiarioTest`/`VaultStoreTest` que dependem de `Migrations`)
- [x] `cd web && npx tsc --noEmit && npm run build`
- [x] Manual (docker/db local): arquivar um chamado → desaparece de "Todos" e do Ctrl+K, aparece no chip "Arquivado"; selecionar 2 → "Exportar (2)" baixa `chamados-<data>.txt` com 2 blocos; "Restaurar" devolve para Aberto.
- [x] Migrar um banco existente na v13 (partindo de backup) e conferir que o novo CHECK aceita as linhas antigas e o novo status.