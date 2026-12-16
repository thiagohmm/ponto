# Ponto SQL — rolagem em todas as áreas + autocomplete no editor (Ctrl+Space)

## Contexto

Dois problemas relatados no cliente SQL (`web-sql/`, empacotado no JAR de `ponto-tools/`):

1. **Rolagem**: em listas/grades longas não aparece barra de rolagem e os itens
   ficam cortados/inacessíveis. O usuário pediu para **auditar e corrigir todas as
   áreas**: grade de resultados do SELECT, navegador de objetos (sidebar), editor
   SQL (texto + numeração de linhas), além de históricos e painéis laterais.
2. **Autocomplete**: ao editar o SQL não há sugestões. Espera-se que `Ctrl+Space`
   (e também ao digitar) ofereça **palavras-chave/comandos SQL + tabelas/views +
   colunas** da conexão atual.

Decisões já confirmadas com o usuário:
- Rolagem: todas as áreas.
- Sugestões: keywords + tabelas + colunas (via backend).
- Gatilho: `Ctrl+Space` **e** automático ao digitar (debounce).
- Editor: manter o `<textarea>` + popup próprio, **sem** dependências novas (nada de CodeMirror).

## Diagnóstico do código atual

### Rolagem
O app usa flexbox com `height: 100vh` e vários níveis de `overflow: hidden`. Quando
algum ancestral tem `overflow: hidden` e o elemento interno não tem altura
limitada (`flex: 1` sem `minHeight: 0`), o conteúdo **cresce e é recortado sem
gerar barra de rolagem** — exatamente o sintoma relatado. Pontos frágeis:

| Arquivo | Linha/área | Problema |
|---|---|---|
| `web-sql/src/screens/SqlEditorTab.tsx` | gutter de linhas (~219-226) | gutter tem `overflow: hidden` e **não acompanha o scroll** do textarea → números desalinham e as últimas linhas ficam sem número |
| `web-sql/src/screens/SqlEditorTab.tsx` | toolbar (~140) e drawer de histórico | toolbar sem `flexShrink: 0` (com `flexWrap` rouba altura do painel de resultados) |
| `web-sql/src/screens/SchemaTree.tsx` | raiz (~146) | `flex: 1` sem `minHeight: 0` |
| `web-sql/src/screens/Editor.tsx` | coluna da sidebar (~366) e wrapper das abas (~400) | sem `minHeight: 0` / `overflow: hidden` |
| `web-sql/src/components/DataViewer.tsx` | centro (~721) | `overflow: auto` mas sem `minHeight: 0`; `<thead>` não é sticky (some ao rolar) |
| `web-sql/src/components/DataViewer.tsx` | apresentações JSON (~1025) e Gráfico (~1067) | JSON usa `height: 100%` dentro de container que já rola; gráfico não tem container rolável próprio |
| `web-sql/src/screens/TableTab.tsx` | sub-abas `columns`/`keys` (~194, ~232) | `flex: 1` sem `minHeight: 0` |
| `web-sql/src/components/GroupingPanel.tsx` | corpo (~162) | idem |
| `web-sql/src/styles.css` | scrollbar (~36-48) | trilho `transparent` → em alguns sistemas a barra fica invisível até hover |

### Autocomplete
- Editor é um `<textarea>` simples (`SqlEditorTab.tsx` ~227-247) — não há popup nem
  qualquer infraestrutura de sugestão.
- Já existem endpoints de metadados reutilizáveis:
  - `GET /api/schema/{connId}/schemas`, `/api/schema/{connId}/{schema}/tables`,
    `/api/schema/{connId}/{schema}/{table}/columns` (`SqlRoutes.java` ~185-208).
  - `SchemaBrowser.schemas/tables/columnsRaw` via `DatabaseMetaData`
    (`ponto-tools/.../adapter/out/jdbc/SchemaBrowser.java`).
  - Porta `SqlDatabasePort` + interactor `BrowseSchemaInteractor`.
- `web-sql/src/utils/sqlFormat.ts` já concentra utilitários de SQL (formatação,
  quotes, `extractStatementAtCursor`) — referência de onde guardar o parser de contexto.
- Dev: `vite` na porta 5174 com proxy `/api` → `127.0.0.1:1990`.

## Abordagem

### Parte A — Rolagem (hardening sistemático)
1. Criar duas classes utilitárias em `styles.css` e usá-las nos pontos listados:
   - `.ds-pane` → `display:flex; flex-direction:column; min-height:0; min-width:0; overflow:hidden`
   - `.ds-scroll` → `flex:1 1 auto; min-height:0; min-width:0; overflow:auto; overscroll-behavior:contain;`
     + trilho visível (`scrollbar-color: #c7c7cc #f2f2f7`) para a barra **sempre** aparecer.
2. Corrigir o gutter do editor: sincronizar `gutter.scrollTop` com o `scrollTop` do
   textarea via `onScroll` (funciona mesmo com `overflow:hidden`), e dar
   `overflow: auto` explícito ao textarea.
3. Sticky header na grade do `DataViewer` (`thead > th { position: sticky; top: 0 }`),
   mantendo a coluna `#` sticky à esquerda já existente.
4. Aplicar `.ds-pane`/`.ds-scroll` nos painéis: grade, JSON, gráfico, registro,
   Saída/Log, navegador, sub-abas da `TableTab`, `GroupingPanel`, `ValuePanel`,
   histórico do editor e drawers de Referências/Estatísticas.

### Parte B — Autocomplete
**Backend (novo endpoint com cache):**
- `SqlDatabasePort.searchObjects(connectionId, prefix, limit)` → implementado em
  `SqlDatabaseAdapter` chamando um novo `SchemaBrowser.searchObjects(conn, prefix, limit)`
  que usa `DatabaseMetaData.getTables(null, null, "%"+prefix+"%", {"TABLE","VIEW"})`
  (rápido: o filtro é feito pelo driver, não listando o catálogo inteiro).
- `SqlCompletionQuery` (porta de entrada) + `SqlCompletionInteractor`:
  - cache em memória por `connectionId` (TTL ~2 min) para schemas/tabelas/colunas já
    buscadas; `invalidate(connectionId)` disponível;
  - filtro `startsWith` (case-insensitive) primeiro, depois `contains`;
  - retorna `{ tables: [{schema,name,type}], columns: [{table,column,type}] }`,
    colunas só quando `table` é informado (evita `getColumns` em massa).
- `SqlRoutes`: `POST /api/completion` `{ connectionId, prefix, schema?, table?, limit? }`.
- Wiring em `SqlToolScope` / `SqlToolApplication`.

**Frontend:**
- `utils/sqlCompletion.ts` — keywords SQL (comum + específicas por banco: `ILIKE`/`RETURNING`
  no PG, `FETCH FIRST`/`SYSDATE` no Oracle, `TOP`/`GETDATE` no SQL Server),
  `detectContext(sqlBeforeCursor)` (após `FROM`/`JOIN`/`UPDATE`/`INTO` → tabela;
  após `SELECT`/`WHERE`/`ON`/`SET`/`BY`/`HAVING` → coluna) e `rank()`.
- `utils/caretCoordinates.ts` — posição do caret via *mirror div* (mede top/left sem
  dependências).
- `components/SqlAutocomplete.tsx` — popup com:
  - `position: fixed` (não é recortado pelo `overflow: hidden` do editor) + flip para
    cima quando falta espaço;
  - navegação `↑/↓`, aceito com `Tab`/`Enter`, fecha com `Esc`/clique fora;
  - lista com `maxHeight: 260` + `overflow: auto` (usa `.ds-scroll`) e
    `scrollIntoView({ block: "nearest" })`;
  - cache de resultados por `connId + prefix` (TTL 60 s) e deduplicação de requisições.
- `SqlEditorTab.tsx` — integração: `Ctrl+Space` força o popup (`preventDefault` para não
  inserir espaço); digitação com debounce ~150 ms abre automaticamente a partir de 1
  caractere; substituição da palavra no caret preservando `selectionStart/End`.
  - Observação: em Linux com IBus/fcitx o `Ctrl+Space` pode ser consumido pelo IME —
    manter também o atalho alternativo `Ctrl+Alt+Space` documentado no tooltip.
- `api.ts` — `apiCompletion()`.

## Arquivos a modificar

Backend (`ponto-tools/src/main/java/ponto/tools/sql/`):
- `adapter/out/jdbc/SchemaBrowser.java` — novo `searchObjects(...)`
- `adapter/out/jdbc/SqlDatabaseAdapter.java` — implementar `searchObjects`
- `application/port/out/SqlDatabasePort.java` — novo método
- `application/port/in/SqlCompletionQuery.java` — **novo**
- `application/usecase/SqlCompletionInteractor.java` — **novo** (cache + ranking)
- `application/port/in/SqlToolScope.java` — expor `sqlCompletion()`
- `bootstrap/SqlToolApplication.java` — wiring
- `adapter/in/web/SqlRoutes.java` — `POST /api/completion`

Frontend (`web-sql/src/`):
- `styles.css` — `.ds-pane`, `.ds-scroll`, trilho de scrollbar visível
- `screens/SqlEditorTab.tsx` — gutter sincronizado, `.ds-pane/.ds-scroll`, autocomplete
- `screens/SchemaTree.tsx` — `minHeight: 0` / `.ds-scroll`
- `screens/Editor.tsx` — sidebar e wrapper de abas com `minHeight: 0`
- `components/DataViewer.tsx` — centro rolável, thead sticky, JSON/gráfico roláveis
- `screens/TableTab.tsx` — sub-abas com `minHeight: 0`
- `components/GroupingPanel.tsx`, `components/ValuePanel.tsx` — corpos roláveis
- `utils/sqlCompletion.ts` — **novo**
- `utils/caretCoordinates.ts` — **novo**
- `components/SqlAutocomplete.tsx` — **novo**
- `api.ts` — `apiCompletion()`

## Reuso
- `SchemaBrowser.schemas/tables/columnsRaw` (`adapter/out/jdbc/SchemaBrowser.java`) —
  metadados para colunas e cache.
- `SqlDatabaseAdapter.withConnection(...)` — acesso padronizado à conexão.
- `BrowseSchemaInteractor` — modelo de interactor fino sobre a porta.
- `web-sql/src/utils/sqlFormat.ts` — convenções de parsing/ident quotes já existentes.
- `.ds-resizer*` em `styles.css` — padrão de estilos utilitários a estender.

## Passos

### Parte A
- [x] 1. `styles.css`: adicionar `.ds-pane`, `.ds-scroll` e trilho de scrollbar visível.
- [x] 2. `SqlEditorTab.tsx`: gutter sincronizado com o scroll do textarea + `overflow:auto`
      no textarea + `flexShrink: 0` na toolbar.
- [x] 3. `SqlEditorTab.tsx`: aplicar `.ds-pane`/`.ds-scroll` no editor, resultados
      (grade/log) e drawer de histórico.
- [x] 4. `SchemaTree.tsx` + `Editor.tsx`: `minHeight: 0` na sidebar e na coluna da
      sidebar; lista com `.ds-scroll`.
- [x] 5. `DataViewer.tsx`: centro com `minHeight: 0`, `<thead>` sticky, JSON e Gráfico
      dentro de `.ds-scroll`.
- [x] 6. `TableTab.tsx`, `GroupingPanel.tsx`, `ValuePanel.tsx`: `minHeight: 0` +
      `.ds-scroll` nos corpos.

### Parte B
- [x] 7. `SchemaBrowser.searchObjects` + `SqlDatabasePort.searchObjects` +
      `SqlDatabaseAdapter`.
- [x] 8. `SqlCompletionQuery` + `SqlCompletionInteractor` (cache TTL, filtro/ranking).
- [x] 9. `SqlToolScope`/`SqlToolApplication` wiring + `SqlRoutes` `POST /api/completion`.
- [x] 10. `utils/sqlCompletion.ts` (keywords + contexto) e `utils/caretCoordinates.ts`.
- [x] 11. `components/SqlAutocomplete.tsx` (popup, teclado, cache, scroll interno).
- [x] 12. Integrar no `SqlEditorTab.tsx` (`Ctrl+Space`, debounce, aceitação) +
      `apiCompletion()` em `api.ts`.
- [x] 13. Teste unitário Java para o filtro/ranking do `SqlCompletionInteractor`
      (mesmo estilo de `ponto-tools/src/test/.../SmokeTest.java`).

## Verificação
- Frontend: `cd web-sql && npm run build` ( roda `tsc -b` + vite, sem erros de tipo ).
- Backend: `mvn -f ponto-tools/pom.xml package` e
  `mvn -f ponto-tools/pom.xml test` (novo teste de completion).
- Manual (dev): `java -jar ponto-tools/target/ponto-tools.jar --no-open` +
  `cd web-sql && npm run dev` (proxy para 1990) e checar:
  - Grade: `SELECT` que retorna 5.000 linhas → barra vertical **e** horizontal visíveis,
    cabeçalho fixo ao rolar.
  - Navegador: schema com 200+ tabelas → rolagem vertical e horizontal OK.
  - Editor: SQL com 200 linhas → rolagem do texto com **numeração de linha alinhada**.
  - Autocomplete: `Ctrl+Space` após `SELECT ` → keywords; após `FROM ` → tabelas;
    após `SELECT * FROM <tabela> WHERE ` → colunas; `↑↓ Tab Enter Esc` funcionando;
    popup não é recortado perto do fundo da janela.
  - Sem sugestão quebrada quando a conexão está desconectada (fallback só keywords,
    sem erro no console).