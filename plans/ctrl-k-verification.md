# Verificação: pesquisa global (Ctrl+K) — OK, sem mudanças necessárias

## Context
Pedido: verificar se a tarefa de busca global via `Ctrl+K` está funcionando.
Resultado da verificação: **está funcionando de ponta a ponta**. Nenhuma mudança de código é necessária.

## O que foi verificado

### Frontend (`web/`)
- `SearchOverlay` montado globalmente em `web/src/App.tsx:143` (disponível em qualquer página).
- Gatilho `Ctrl/Cmd+K` em `web/src/ui/SearchOverlay.tsx:66` — ignora deliberadamente o evento
  quando o foco está em `INPUT`/`TEXTAREA`/`contentEditable` (para não conflitar com digitação).
- Bundle buildado (`web/dist/assets/index-qU6aU7Ry.js`, 03/12 21:10) mais novo que todos os fontes
  e já contém a overlay (`Cmd/Ctrl+K` no JS, `search-dialog` no CSS).

### Backend (Java)
- `GET /api/search` e `GET /api/snippets` registrados em `ponto/adapter/in/web/SearchRoutes.java`,
  ligados em `Web.java:195`.
- `GlobalSearchInteractor` (notas + chamados + cartões) instanciado em `PontoApplication.java:299`.

### Testes (todos passando)
- Web: `SearchOverlay.test.tsx` + `globalSearch.test.ts` → **19/19 passando**
  (abrir com Cmd/Ctrl+K, debounce, navegação ↑↓/Enter/Esc, descriptografia de conexões).
- Java: `GlobalSearchInteractorTest` → **5/5 passando**.

### Servidor ao vivo (porta 3000)
- `curl /api/search?q=teste` → `401 Unauthorized`: endpoint existe e responde no processo
  em execução (exige login, comportamento esperado).

## Notas de uso (não são bugs)
- `Ctrl+K` é bloqueado quando o cursor está dentro de um campo de texto — usar fora de inputs.
- Se a aba do navegador tiver bundle antigo, `Ctrl+Shift+R` resolve.

## Steps
- [x] Nenhuma implementação necessária — tarefa de verificação concluída com sucesso.

## Verification
- Reexecutar: `cd web && npx vitest run test/SearchOverlay.test.tsx test/globalSearch.test.ts`
- `mvn -q test -Dtest=GlobalSearchInteractorTest`
- Manual: logar em `http://localhost:3000`, pressionar `Ctrl+K` fora de inputs, digitar e navegar.