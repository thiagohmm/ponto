# Cliente SQL local (SQL Developer / DBeaver-like)

## Contexto
Criar um cliente SQL local, no mesmo padrão do `http-tool` (Javalin + 127.0.0.1 + SPA estática + token por processo + keychain do SO), com suporte a Oracle, PostgreSQL, MySQL e SQL Server via JDBC. Referência: https://github.com/dbeaver/cloudbeaver (branch `devel`), as funcionalidades úteis do MVP dela.

## Backend — novo módulo Maven `sql-tool/` (jar `ponto-sql.jar`)
Mesmo estilo do `http-tool/`: shade plugin, main `ponto.sql.SqlTool`, bind loopback, token por processo, UI no classpath.

- `SqlTool` — main; parse args (--port, --no-open); instala shade; token; SecurityGuard reusado
- `SqlStore` — JSON de conexões em `~/.ponto/sql/connections.json` (equivalente ao CollectionStore); senhas em Keychain
- `Keychain`/`KeychainFactory`/`KeychainLinux|Mac|Windows` — copiar padrão do http-tool
- `DbConnection` / `ConnectionManager` — conexões JDBC com pool por conexão (HikariCP ou puro JDBC); `getConnection(connId)` reusa
- `JdbcExecutor` — executa SQL com prepared statements; retorna `QueryResult(columns, rows, totalRows, elapsedMs, truncated)`; LIMIT configurável; streaming para grids grandes
- `SchemaBrowser` — `listSchemas()`, `listTables(schema)`, `listColumns(table)` via DatabaseMetaData
- `EditService` — CRUD de linhas via SQL gerado (INSERT/UPDATE/DELETE) com metadados de tipos inferidos
- `ExportService` — CSV e JSON (e XLS se couber no corte)
- `SqlRoutes` — REST: /api/connections, /api/execute, /api/schema, /api/table-data, /api/edit, /api/export
- `SecurityGuard` — CSRF/token (copiado/adaptado do http-tool)
- Drivers embutidos no JAR (shade): `org.postgresql:postgresql:42.7.8` (mesmo do projeto), `com.mysql:mysql-connector-j:8.4.x`, `com.oracle.database.jdbc:ojdbc11`, `com.microsoft.sqlserver:mssql-jdbc:12.8.x`

## Frontend — `web-sql/` (React 19 + Vite + TS, copiar padrão de `web/`)
- `index.html` + `vite.config.ts` + `tsconfig` igual a `web/`
- `src/main.tsx`, `src/App.tsx` (shell), `src/api.ts` (todos os chamados REST)
- `src/screens/ConnectionList.tsx` — lista de conexões, formulário de nova conexão (host/porta/db/user)
- `src/screens/Editor.tsx` — textarea/editor SQL, atalho Run, resultado em grid com paginação, schema sidebar
- `src/screens/SchemaTree.tsx` — árvore databases → schemas → tabelas/views, clicar tabela abre data browser
- `src/screens/TableData.tsx` — grid de resultados editável (inline edit, add row, delete row)
- `src/screens/ExportDialog.tsx` — exportar CSV/JSON
- Build output em `web-sql/dist`, servido via static files maven (webapp)

## Arquivos para reutilizar de `http-tool/`
- `SecurityGuard.java`, `TokenUtil.java`, `KeychainFactory.java`, `Keychain.java`, `KeychainLinux.java`, `KeychainMac.java`, `KeychainWindows.java`, `CollectionStore.java` (padrão JSON store), `JsonMap.java`, `IdleMouse` (opcional), `KeepScreenOn` (opcional), `RemoteSync` (opcional — sincronizar conexões via Ponto DB)
- `http-tool/pom.xml` como template do shade config

## Banco de referência
Nenhum existente — module novo, sem migrations.

## Passos
1. Criar `sql-tool/pom.xml` + `sql-tool/src/main/java/ponto/sql/SqlTool.java` com shade e args
2. `Keychain`/`KeychainFactory` copiados + `SqlStore` para conexões
3. `ConnectionManager` + `JdbcExecutor` + `SchemaBrowser` + testes
4. `SqlRoutes` REST + SecurityGuard
5. `web-sql/` scaffold (vite) e screens: conexões, editor, schema tree, data grid, export
6. Teste end-to-end com PostgreSQL local

## Verificar
- `mvn package` em `sql-tool/` → `ponto-sql.jar`
- Adicionar conexão PostgreSQL local na UI → listar schemas → executar `SELECT 1` → editar linha
- Oracle/MySQL/SQL Server: smoke test de `SELECT 1` quando disponíveis
