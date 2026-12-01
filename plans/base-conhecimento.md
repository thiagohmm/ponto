# Evoluir a Base de Conhecimento (Notas)

## Context
As notas (`note`, `note_tag`, `note_file`) hoje suportam markdown simples (custom parser), pastas, tags e anexos. Pedido: **links entre documentos, snippets de código, templates, versionamento e busca semântica**. UI integrada na página de notas atual.

## Decisões tomadas com o usuário
- Escopo: **tudo**, completa
- Busca semântica: **pgvector + embeddings via provedor LLM já existente na infra** (Ollama; OpenAI-compatível futura). Requer `CREATE EXTENSION vector` no servidor.
- Links: **wikilink `[[Título]]` + link markdown** para notas
- Templates: **tabela `note_template` por empresa, CRUD na UI**
- Código: **tokenizer minimalista próprio (sem dependência) + botão copiar**
- Versionamento: **histórico com diff e restauração**

## Approach

### Backend (Java / PostgreSQL)
1. **Migrations v11** (`VERSION` 10→11):
   - `CREATE EXTENSION IF NOT EXISTS vector` (com fallback de degradação: se não houver extensão, salvar/ignorar embeddings sem quebrar)
   - `note_revision(id BIGSERIAL PK, note_id INT REFERENCES note(id) ON DELETE CASCADE, title TEXT, body TEXT, created TEXT, UNIQUE(note_id,created)? no — created como timestamp)` — armazenar snapshot completo por revisão
   - `note_template(id BIGSERIAL PK, company_id, name, body, created)`
   - `note_embedding(note_id INT PK REFERENCES note(id) ON DELETE CASCADE, embedding vector(?), model TEXT, created TEXT)` — dimensão fixada por modelo; gravar dim junto
   - `note_link(source_note_id INT REFERENCES note(id) ON DELETE CASCADE, target_note_id INT REFERENCES note(id) ON DELETE CASCADE, kind TEXT CHECK(kind IN ('wikilink','md')), PRIMARY KEY(source_note_id, target_note_id, kind))`
2. **NotesStore**:
   - `saveRevision` automático em cada update (snapshot título+corpo; limite, ex.: últimas 50 por nota, prune antigas)
   - `listRevisions(noteId)`, `revision(noteId, revId)`, `restoreRevision(noteId, revId)` (recria revision atual com histórico + restaura snapshot)
   - `listTemplates()/createTemplate/updateTemplate/deleteTemplate`
   - Extrair links na criação/edição da nota: regex `\[\[([^\]|]+)(?:\|([^\]]+))?\]\]` e markdown `\[...\]\((?:/notes/)?(\d+)\)`; resolver títulos para IDs (`byTitle`); gravar em `note_link`; remover links obsoletos
   - `linksOut(noteId)` e `linksIn(noteId)` (backlinks)
   - `semanticSearch(q, limit)`: gera embedding da query via Ollama (`/api/embed`, `PONTO_OLLAMA_URL`/`PONTO_EMBED_MODEL`); consulta `note_embedding` por distância cosseno; combina com texto atual
   - `embedNote(noteId)` (enfileirar após create/update; falhas degradam silenciosamente, como `Assist`)
3. **Assist-like client**: `Embedder` em `infra/` (padrão `Assist`: URI, model, timeout curto, nunca quebra a operação principal)
4. **Service + NoteRoutes**:
   - `GET /api/notes/{id}/revisions`, `GET /api/notes/{id}/revisions/{rid}`, `POST /api/notes/{id}/revisions/{rid}/restore`
   - `GET /api/note-templates`, `POST /api/note-templates`, `PUT /api/note-templates/{id}`, `DELETE /api/note-templates/{id}`
   - `GET /api/notes/{id}/links` (saída) e `GET /api/notes/{id}/backlinks` (entrada)
   - `GET /api/notes/search?q=...&mode=text|semantic` (ou `mode` no `/notes` existente)

### Frontend (React / Vite)
5. **md.tsx + noteBodyDom.ts**:
   - Renderer: `[[wikilink]]` → `<a>` navegação para `#/notes/{id}`; link markdown para nota → mesmo
   - Fence de código: tokenizer próprio (palavras-chave, strings, comentários, números, tags HTML/XML) + botão "Copiar" no canto do bloco
6. **Notes.tsx** (integrada):
   - Painel **Histórico**: lista de versões, visualização do diff (ou snapshot) e botão restaurar
   - Seletor de **templates** ao criar nota + gerenciamento (CRUD simples)
   - Toggle **busca semântica** na barra de busca + destaque de matches
   - Seção **Links / Backlinks** na visualização da nota
7. **api.ts + types.ts**: métodos novos; tipos `NoteRevision`, `NoteTemplate`, `NoteLink`

## Files to modify
- `src/main/java/ponto/infra/Migrations.java` (v11)
- `src/main/java/ponto/infra/NotesStore.java` (revisões, templates, links, embeddings, busca)
- `src/main/java/ponto/app/NotesApp.java` (fachada)
- `src/main/java/ponto/app/Service.java` (métodos delegação)
- `src/main/java/ponto/controller/NoteRoutes.java` (endpoints)
- `src/main/java/ponto/infra/Embedder.java` (novo, análogo a `Assist`)
- `web/src/md.tsx`, `web/src/noteBodyDom.ts`, `web/src/pages/Notes.tsx`, `web/src/api.ts`, `web/src/types.ts`

## Reuse
- `infra/Assist.java` — padrão para `Embedder` (Ollama, timeouts, degradação silenciosa)
- `NotesStore.fold()` e haystack de busca — base da busca textual
- `noteSearch.ts` (frontend) — mesmo padrão de normalização
- `Migrations` — versionamento v10→v11

## Steps
- [x] Migration v11 (tabelas + `vector`)
- [x] `Embedder` + `note_embedding` + `embedNote` pós-save
- [x] Revisions: tabela, snapshot no update, API list/get/restore, `note_revision`
- [x] Templates: CRUD (backend + API)
- [x] Links: extração/tabela `note_link`, endpoints, backlinks
- [x] Busca semântica: `semanticSearch` + endpoint + integração
- [x] Frontend renderer: wikilinks + code fences com highlight/copy
- [x] Frontend: histórico (diff/restore), templates CRUD/seletor, toggle busca semântica, links/backlinks
- [x] Testes backend (revisões, templates, links, embeddings degrade, semântica) e frontend (renderer, search toggle)
- [x] Documentação: `docs/backend.md` e README

## Verification
- `./gradlew test` (backend) e `npm test` em `web/` (frontend)
- Manual: criar/editar notas com `[[wikilink]]`, ver histórico, restaurar, buscar semântica
- Checklist de migração: banco com v10 → v11 aplicado; banco antigo sem `vector` → degradação silenciosa
