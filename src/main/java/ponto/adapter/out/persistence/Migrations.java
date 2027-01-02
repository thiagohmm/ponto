package ponto.adapter.out.persistence;

import ponto.domain.exception.Problema;

import java.sql.SQLException;
import java.sql.Statement;

/**
 * Versioned upgrades on Postgres. Fresh installs create the current schema
 * in one atomic transaction. Existing databases walk the chain: each step runs
 * in its own transaction and records the version it just produced, so a
 * v5 database gains day_digest and then the vault instead of being stamped
 * with the final version half-way through.
 */
public final class Migrations {
    public static final int VERSION = 19;

    static void apply(Db db) {
        int version = 0;
        if (db.hasTable("schema_migrations")) version = db.migrationVersion();
        if (version > VERSION) throw new Problema("banco de uma versão mais recente; restaure o backup para voltar");
        if (version == VERSION) return;
        if (version == 0) {
            db.transaction(() -> {
                schema(db);
                db.exec("CREATE TABLE schema_migrations (version INTEGER NOT NULL PRIMARY KEY)");
                db.exec("INSERT INTO schema_migrations(version) VALUES(" + VERSION + ")");
                seedCompany(db);
                return null;
            });
            return;
        }
        if (version == 5) {
            db.transaction(() -> {
                createDayDigest(db);
                // Record 6, not 7: the next step still has to run.
                db.exec("UPDATE schema_migrations SET version = 6");
                return null;
            });
            version = 6;
        }
        if (version == 6) {
            db.transaction(() -> {
                createVault(db);
                // Record 7, not 8: the next step still has to run.
                db.exec("UPDATE schema_migrations SET version = 7");
                return null;
            });
            version = 7;
        }
        if (version == 7) {
            db.transaction(() -> {
                createKanbanActivity(db);
                db.exec("UPDATE schema_migrations SET version = 8");
                return null;
            });
            version = 8;
        }
        if (version == 8) {
            db.transaction(() -> {
                createHttpClientCollection(db);
                db.exec("UPDATE schema_migrations SET version = 9");
                return null;
            });
            version = 9;
        }
        if (version == 9) {
            db.transaction(() -> {
                addFactsHash(db);
                db.exec("UPDATE schema_migrations SET version = " + VERSION);
                return null;
            });
            return;
        }
        if (version == 10) {
            db.transaction(() -> {
                createKnowledgeBase(db);
                db.exec("UPDATE schema_migrations SET version = " + VERSION);
                return null;
            });
            return;
        }
        if (version == 11) {
            db.transaction(() -> {
                createSqlClientConnections(db);
                db.exec("UPDATE schema_migrations SET version = 12");
                return null;
            });
            version = 12;
        }
        if (version == 12) {
            db.transaction(() -> {
                createSupportTickets(db);
                db.exec("UPDATE schema_migrations SET version = 13");
                return null;
            });
            version = 13;
        }
        if (version == 13) {
            db.transaction(() -> {
                // v14: chamados podem ser arquivados; o CHECK passa a aceitar 'arquivado'.
                db.exec("ALTER TABLE support_ticket DROP CONSTRAINT IF EXISTS support_ticket_status_check");
                db.exec("ALTER TABLE support_ticket ADD CONSTRAINT support_ticket_status_check CHECK "
                        + "(status IN ('aberto','em_andamento','aguardando','resolvido','fechado','arquivado'))");
                db.exec("UPDATE schema_migrations SET version = 14");
                return null;
            });
            version = 14;
        }
        if (version == 14) {
            db.transaction(() -> {
                // v15: seção Documentos — tabelas novas, nada existente é alterado.
                createDocuments(db);
                db.exec("UPDATE schema_migrations SET version = 15");
                return null;
            });
            version = 15;
        }
        if (version == 15) {
            db.transaction(() -> {
                // v16: vencimento opcional do cartão kanban (ISO yyyy-MM-dd ou vazio).
                addCardDue(db);
                db.exec("UPDATE schema_migrations SET version = 16");
                return null;
            });
            version = 16;
        }
        if (version == 16) {
            db.transaction(() -> {
                // v17: período de acúmulo do banco de horas por empresa.
                addBankPeriod(db);
                // Record 17, not 18: the next step still has to run.
                db.exec("UPDATE schema_migrations SET version = 17");
                return null;
            });
            version = 17;
        }
        if (version == 17) {
            db.transaction(() -> {
                // v18: tolerância de atraso por empresa, em minutos (vazio = padrão 5).
                addTolerance(db);
                // Record 18, not 19: the next step still has to run.
                db.exec("UPDATE schema_migrations SET version = 18");
                return null;
            });
            version = 18;
        }
        if (version == 18) {
            db.transaction(() -> {
                // v19: projeto livre no cartão kanban; cartões legados herdam
                // raptor/tradenxt do título.
                addCardProject(db);
                db.exec("UPDATE schema_migrations SET version = " + VERSION);
                return null;
            });
            return;
        }
        throw new Problema("banco PostgreSQL da versão " + version + "; migre para a v" + VERSION + " manualmente");
    }

    private static void seedCompany(Db db) {
        String name = db.cfg("who");
        if (name.isEmpty()) name = "Empresa";
        try (var q = db.conn().prepareStatement(
                "INSERT INTO company(name, off, daily) VALUES(?,?,?)", Statement.RETURN_GENERATED_KEYS)) {
            q.setString(1, name);
            q.setString(2, db.cfg("off"));
            q.setString(3, db.cfg("daily"));
            q.executeUpdate();
            int id = 0;
            try (var ks = q.getGeneratedKeys()) { if (ks.next()) id = ks.getInt(1); }
            db.setCfg("company", String.valueOf(id));
            seedKanbanColumns(db, id);
        } catch (SQLException e) { throw new Problema("migração: " + e.getMessage()); }
    }

    private static void schema(Db db) {
        String created = "crea TEXT NOT NULL DEFAULT to_char(now(), 'YYYY-MM-DD HH24:MI')";
        String company = "company_id INTEGER NOT NULL REFERENCES company(id)";

        db.exec("CREATE TABLE company ("
                + "id BIGSERIAL PRIMARY KEY, name TEXT NOT NULL DEFAULT '', "
                + "off TEXT NOT NULL DEFAULT '', daily TEXT NOT NULL DEFAULT '', "
                + "bank_period TEXT NOT NULL DEFAULT 'continuous', "
                + "tolerance TEXT NOT NULL DEFAULT '', " + created + ")");

        db.exec("CREATE TABLE ponto ("
                + "id BIGSERIAL PRIMARY KEY, dia TEXT NOT NULL, tin TEXT, tout TEXT, "
                + "just TEXT NOT NULL DEFAULT '', " + created + ", " + company + ")");
        db.exec("CREATE INDEX ix_ponto_dia ON ponto(dia)");
        db.exec("CREATE INDEX ix_ponto_company ON ponto(company_id, dia)");

        db.exec("CREATE TABLE dia_flag ("
                + company + ", dia TEXT NOT NULL, flag TEXT NOT NULL DEFAULT 'falta' "
                + "CHECK(flag IN ('falta','normal')), PRIMARY KEY (company_id, dia))");

        db.exec("CREATE TABLE cfg (k TEXT PRIMARY KEY, v TEXT NOT NULL DEFAULT '')");

        db.exec("CREATE TABLE folder ("
                + "id BIGSERIAL PRIMARY KEY, parent INTEGER, name TEXT NOT NULL DEFAULT '', "
                + created + ", " + company + ", UNIQUE(id, company_id), "
                + "FOREIGN KEY(parent, company_id) REFERENCES folder(id, company_id))");

        db.exec("CREATE TABLE note ("
                + "id BIGSERIAL PRIMARY KEY, title TEXT NOT NULL DEFAULT '', body TEXT NOT NULL DEFAULT '', "
                + created + ", upd TEXT NOT NULL DEFAULT to_char(now(), 'YYYY-MM-DD HH24:MI'), "
                + "folder_id INTEGER, " + company + ", revision INTEGER NOT NULL DEFAULT 1 CHECK(revision > 0), "
                + "UNIQUE(id, company_id), FOREIGN KEY(folder_id, company_id) REFERENCES folder(id, company_id))");

        db.exec("CREATE TABLE tag ("
                + "id BIGSERIAL PRIMARY KEY, name TEXT NOT NULL DEFAULT '', color TEXT NOT NULL DEFAULT '', "
                + created + ", " + company + ")");

        db.exec("CREATE TABLE note_tag ("
                + "note_id INTEGER NOT NULL REFERENCES note(id) ON DELETE CASCADE, "
                + "tag_id INTEGER NOT NULL REFERENCES tag(id) ON DELETE CASCADE, "
                + "PRIMARY KEY(note_id, tag_id))");

        db.exec("CREATE TABLE note_file ("
                + "id BIGSERIAL PRIMARY KEY, note_id INTEGER NOT NULL REFERENCES note(id) ON DELETE CASCADE, "
                + "name TEXT NOT NULL DEFAULT '', key TEXT NOT NULL UNIQUE, "
                + "size INTEGER NOT NULL DEFAULT 0 CHECK(size >= 0), ctype TEXT NOT NULL DEFAULT '', "
                + created + ", state TEXT NOT NULL DEFAULT 'ready' CHECK(state IN ('uploading','ready','failed')))");

        db.exec("CREATE TABLE kanban_column ("
                + "id BIGSERIAL PRIMARY KEY, name TEXT NOT NULL DEFAULT '', "
                + "position INTEGER NOT NULL DEFAULT 0, " + created + ", " + company
                + ", UNIQUE(id, company_id))");

        db.exec("CREATE TABLE kanban_card ("
                + "id BIGSERIAL PRIMARY KEY, column_id INTEGER NOT NULL, "
                + "title TEXT NOT NULL DEFAULT '', body TEXT NOT NULL DEFAULT '', "
                + "done TEXT NOT NULL DEFAULT '', due TEXT NOT NULL DEFAULT '', "
                + "project TEXT NOT NULL DEFAULT '', position INTEGER NOT NULL DEFAULT 0, "
                + "revision INTEGER NOT NULL DEFAULT 1 CHECK(revision > 0), "
                + created + ", upd TEXT NOT NULL DEFAULT to_char(now(), 'YYYY-MM-DD HH24:MI'), "
                + company + ", UNIQUE(id, company_id), "
                + "FOREIGN KEY(column_id, company_id) REFERENCES kanban_column(id, company_id))");

        db.exec("CREATE TABLE kanban_block ("
                + "id BIGSERIAL PRIMARY KEY, card_id INTEGER NOT NULL, kind TEXT NOT NULL, "
                + "reason TEXT NOT NULL, " + created + ", cleared TEXT, " + company + ", "
                + "UNIQUE(id, company_id), FOREIGN KEY(card_id, company_id) REFERENCES kanban_card(id, company_id))");

        createKanbanActivity(db);

        db.exec("CREATE TABLE kanban_card_file ("
                + "id BIGSERIAL PRIMARY KEY, card_id INTEGER NOT NULL REFERENCES kanban_card(id) ON DELETE CASCADE, "
                + "name TEXT NOT NULL DEFAULT '', key TEXT NOT NULL UNIQUE, "
                + "size INTEGER NOT NULL DEFAULT 0 CHECK(size >= 0), ctype TEXT NOT NULL DEFAULT '', "
                + created + ", state TEXT NOT NULL DEFAULT 'ready' CHECK(state IN ('uploading','ready','failed')))");

        db.exec("CREATE TABLE object_job ("
                + "key TEXT PRIMARY KEY, operation TEXT NOT NULL CHECK(operation IN ('PUT','DELETE')), "
                + "path TEXT NOT NULL DEFAULT '', ctype TEXT NOT NULL DEFAULT '', "
                + "attempts INTEGER NOT NULL DEFAULT 0, last_error TEXT NOT NULL DEFAULT '')");

        createVault(db);
        createDayDigest(db);
        createHttpClientCollection(db);
        createSqlClientConnections(db);
        createKnowledgeBase(db);
        createSupportTickets(db);
        createDocuments(db);

        db.exec("CREATE INDEX ix_note_upd ON note(upd)");
        db.exec("CREATE INDEX ix_note_company ON note(company_id, upd)");
        db.exec("CREATE INDEX ix_note_folder ON note(folder_id)");
        db.exec("CREATE INDEX ix_folder_parent ON folder(parent)");
        db.exec("CREATE INDEX ix_folder_company ON folder(company_id, parent)");
        db.exec("CREATE INDEX ix_tag_company ON tag(company_id)");
        db.exec("CREATE INDEX ix_note_tag_tag ON note_tag(tag_id)");
        db.exec("CREATE INDEX ix_note_file_note ON note_file(note_id)");
        db.exec("CREATE INDEX ix_kanban_column_company ON kanban_column(company_id, position)");
        db.exec("CREATE INDEX ix_kanban_card_column ON kanban_card(company_id, column_id, position)");
        db.exec("CREATE INDEX ix_kanban_block_card ON kanban_block(company_id, card_id, id)");
        db.exec("CREATE UNIQUE INDEX ux_kanban_block_open ON kanban_block(company_id, card_id) WHERE cleared IS NULL");
        db.exec("CREATE INDEX ix_kanban_card_file_card ON kanban_card_file(card_id)");

        db.exec("CREATE FUNCTION check_note_tag_company() RETURNS trigger AS $$ "
                + "BEGIN "
                + "IF (SELECT company_id FROM note WHERE id = NEW.note_id) != (SELECT company_id FROM tag WHERE id = NEW.tag_id) "
                + "THEN RAISE EXCEPTION 'tag de outra empresa'; END IF; "
                + "RETURN NEW; END $$ LANGUAGE plpgsql");
        db.exec("CREATE TRIGGER trg_note_tag_company BEFORE INSERT ON note_tag "
                + "FOR EACH ROW EXECUTE FUNCTION check_note_tag_company()");
    }

    /**
     * Kanban day activity ("kafeine"): one row per move into Em andamento/Feito,
     * block or edit. Titles are snapshotted at event time; rows older than
     * 5 days are pruned by KanbanStore on every write.
     */
    static void createKanbanActivity(Db db) {
        String created = "crea TEXT NOT NULL DEFAULT to_char(now(), 'YYYY-MM-DD HH24:MI')";
        String company = "company_id INTEGER NOT NULL REFERENCES company(id)";
        db.exec("CREATE TABLE kanban_activity ("
                + "id BIGSERIAL PRIMARY KEY, card_id INTEGER NOT NULL REFERENCES kanban_card(id) ON DELETE CASCADE, "
                + "title TEXT NOT NULL DEFAULT '', "
                + "kind TEXT NOT NULL CHECK(kind IN ('moved','blocked','edited')), "
                + "column_name TEXT NOT NULL DEFAULT '', " + created + ", " + company + ")");
        db.exec("CREATE INDEX ix_kanban_activity_company_crea ON kanban_activity(company_id, crea)");
    }

    /** v10: day_digest stores a hash of the facts it was computed from. */
    static void addFactsHash(Db db) {
        db.exec("ALTER TABLE day_digest ADD COLUMN IF NOT EXISTS facts_hash TEXT NOT NULL DEFAULT ''");
    }

    /** v16: optional kanban card due date (ISO yyyy-MM-dd, empty when unset). */
    static void addCardDue(Db db) {
        db.exec("ALTER TABLE kanban_card ADD COLUMN IF NOT EXISTS due TEXT NOT NULL DEFAULT ''");
    }

    /**
     * v19: free-text project on kanban cards. Legacy cards keep their title as
     * the source of truth: anything mentioning "raptor" (any case) belongs to
     * the raptor project, the rest to tradenxt. The WHERE guard keeps the
     * backfill idempotent and never reclassifies cards edited after the upgrade.
     */
    static void addCardProject(Db db) {
        db.exec("ALTER TABLE kanban_card ADD COLUMN IF NOT EXISTS project TEXT NOT NULL DEFAULT ''");
        db.exec("UPDATE kanban_card SET project = CASE WHEN lower(title) LIKE '%raptor%' THEN 'raptor' ELSE 'tradenxt' END "
                + "WHERE project = ''");
    }

    /**
     * v17: how the hours bank accumulates per company — a BankPeriod wire
     * value; existing companies keep the continuous (never-resetting) bank.
     */
    static void addBankPeriod(Db db) {
        db.exec("ALTER TABLE company ADD COLUMN IF NOT EXISTS bank_period TEXT NOT NULL DEFAULT 'continuous'");
    }

    /**
     * v18: per-company lateness tolerance, in whole minutes. Blank keeps the
     * 5-minute default; existing companies are unaffected until one sets it.
     */
    static void addTolerance(Db db) {
        db.exec("ALTER TABLE company ADD COLUMN IF NOT EXISTS tolerance TEXT NOT NULL DEFAULT ''");
    }

    /**
     * Knowledge base: version snapshots, reusable templates, inter-note links
     * and embeddings for semantic search. The embedding column uses pgvector
     * when the extension is installed; otherwise it falls back to a plain TEXT
     * column and NotesStore computes the similarity itself, so notes keep
     * working on databases without the extension.
     */
    static void createKnowledgeBase(Db db) {
        String created = "crea TEXT NOT NULL DEFAULT to_char(now(), 'YYYY-MM-DD HH24:MI')";
        db.exec("CREATE TABLE note_revision ("
                + "id BIGSERIAL PRIMARY KEY, note_id INTEGER NOT NULL REFERENCES note(id) ON DELETE CASCADE, "
                + "title TEXT NOT NULL DEFAULT '', body TEXT NOT NULL DEFAULT '', "
                + "created TEXT NOT NULL DEFAULT to_char(now(), 'YYYY-MM-DD HH24:MI:SS.MS'))");
        db.exec("CREATE INDEX ix_note_revision_note ON note_revision(note_id, id DESC)");
        db.exec("CREATE TABLE note_template ("
                + "id BIGSERIAL PRIMARY KEY, company_id INTEGER NOT NULL REFERENCES company(id), "
                + "name TEXT NOT NULL DEFAULT '', body TEXT NOT NULL DEFAULT '', " + created + ")");
        db.exec("CREATE INDEX ix_note_template_company ON note_template(company_id, lower(name), id)");
        db.exec("CREATE TABLE note_link ("
                + "source_note_id INTEGER NOT NULL REFERENCES note(id) ON DELETE CASCADE, "
                + "target_note_id INTEGER NOT NULL REFERENCES note(id) ON DELETE CASCADE, "
                + "kind TEXT NOT NULL DEFAULT 'wikilink' CHECK (kind IN ('wikilink','md')), "
                + "PRIMARY KEY (source_note_id, target_note_id, kind))");
        db.exec("CREATE INDEX ix_note_link_target ON note_link(target_note_id, source_note_id)");
        // Probe rather than CREATE EXTENSION: installing an extension needs
        // privileges a migration should not require, and a failed statement
        // inside a transaction would abort it. NotesStore re-probes before
        // writing embeddings and falls back to TEXT similarity when the
        // extension is missing.
        boolean hasVector = false;
        try (var q = db.conn().prepareStatement("SELECT 1 FROM pg_extension WHERE extname = 'vector'")) {
            try (var rs = q.executeQuery()) { hasVector = rs.next(); }
        } catch (java.sql.SQLException e) { hasVector = false; }
        if (hasVector) {
            db.exec("CREATE TABLE note_embedding ("
                    + "note_id INTEGER PRIMARY KEY REFERENCES note(id) ON DELETE CASCADE, "
                    + "embedding vector NOT NULL, model TEXT NOT NULL DEFAULT '', "
                    + "created TEXT NOT NULL DEFAULT to_char(now(), 'YYYY-MM-DD HH24:MI:SS.MS'))");
        } else {
            db.exec("CREATE TABLE note_embedding ("
                    + "note_id INTEGER PRIMARY KEY REFERENCES note(id) ON DELETE CASCADE, "
                    + "embedding TEXT NOT NULL DEFAULT '[]', model TEXT NOT NULL DEFAULT '', "
                    + "created TEXT NOT NULL DEFAULT to_char(now(), 'YYYY-MM-DD HH24:MI:SS.MS'))");
        }
    }

    static void createDayDigest(Db db) {
        String created = "crea TEXT NOT NULL DEFAULT to_char(now(), 'YYYY-MM-DD HH24:MI')";
        String company = "company_id INTEGER NOT NULL REFERENCES company(id)";
        db.exec("CREATE TABLE day_digest ("
                + company + ", dia TEXT NOT NULL, "
                + "summary TEXT NOT NULL DEFAULT '', facts TEXT NOT NULL DEFAULT '', "
                + "facts_hash TEXT NOT NULL DEFAULT '', "
                + "model TEXT NOT NULL DEFAULT '', " + created + ", "
                + "upd TEXT NOT NULL DEFAULT to_char(now(), 'YYYY-MM-DD HH24:MI'), "
                + "PRIMARY KEY (company_id, dia))");
    }

    /** Shared ponto-sql connections per company. */
    static void createSqlClientConnections(Db db) {
        String created = "crea TEXT NOT NULL DEFAULT to_char(now(), 'YYYY-MM-DD HH24:MI')";
        String company = "company_id INTEGER NOT NULL REFERENCES company(id)";
        db.exec("CREATE TABLE sql_client_connections ("
                + company + " PRIMARY KEY, "
                + "blob TEXT NOT NULL DEFAULT '{}', "
                + "revision BIGINT NOT NULL DEFAULT 0, "
                + created + ", "
                + "upd TEXT NOT NULL DEFAULT to_char(now(), 'YYYY-MM-DD HH24:MI'))");
    }

    /** v13/v14: Per-company support ticket links with optional references to notes and kanban cards. */
    static void createSupportTickets(Db db) {
        String created = "crea TEXT NOT NULL DEFAULT to_char(now(), 'YYYY-MM-DD HH24:MI')";
        String company = "company_id INTEGER NOT NULL REFERENCES company(id)";
        db.exec("CREATE TABLE support_ticket ("
                + "id SERIAL PRIMARY KEY, "
                + company + ", "
                + "code TEXT NOT NULL DEFAULT '', "
                + "title TEXT NOT NULL, "
                + "url TEXT NOT NULL, "
                + "status TEXT NOT NULL DEFAULT 'aberto' "
                + "CHECK (status IN ('aberto','em_andamento','aguardando','resolvido','fechado','arquivado')), "
                + "system TEXT NOT NULL DEFAULT '', "
                + "opened_at TEXT NOT NULL, "
                + "notes TEXT NOT NULL DEFAULT '', "
                + "note_id INTEGER REFERENCES note(id) ON DELETE SET NULL, "
                + "kanban_card_id INTEGER REFERENCES kanban_card(id) ON DELETE SET NULL, "
                + "revision INTEGER NOT NULL DEFAULT 1 CHECK (revision > 0), "
                + created + ", "
                + "upd TEXT NOT NULL DEFAULT to_char(now(), 'YYYY-MM-DD HH24:MI'))");
        db.exec("CREATE INDEX ix_support_ticket_company ON support_ticket(company_id, status, opened_at DESC, id DESC)");
        db.exec("CREATE INDEX ix_support_ticket_note ON support_ticket(note_id) WHERE note_id IS NOT NULL");
        db.exec("CREATE INDEX ix_support_ticket_kanban ON support_ticket(kanban_card_id) WHERE kanban_card_id IS NOT NULL");
    }

    /**
     * v15: the documents section. Purely additive — no existing table is
     * touched. Document bytes live in the object store under the "doc/" key
     * prefix; async sync reuses the object_job queue.
     */
    static void createDocuments(Db db) {
        String created = "crea TEXT NOT NULL DEFAULT to_char(now(), 'YYYY-MM-DD HH24:MI')";
        String company = "company_id INTEGER NOT NULL REFERENCES company(id)";
        db.exec("CREATE TABLE IF NOT EXISTS doc_file ("
                + "id BIGSERIAL PRIMARY KEY, " + company + ", "
                + "name TEXT NOT NULL DEFAULT '', "
                + "key TEXT NOT NULL UNIQUE, "
                + "size BIGINT NOT NULL DEFAULT 0 CHECK(size >= 0), "
                + "ctype TEXT NOT NULL DEFAULT '', " + created + ", "
                + "state TEXT NOT NULL DEFAULT 'ready' CHECK(state IN ('uploading','ready','failed')))");
        db.exec("CREATE INDEX IF NOT EXISTS ix_doc_file_company ON doc_file(company_id, id DESC)");
        db.exec("CREATE TABLE IF NOT EXISTS doc_tag ("
                + "id BIGSERIAL PRIMARY KEY, " + company + ", "
                + "name TEXT NOT NULL DEFAULT '', "
                + "color TEXT NOT NULL DEFAULT '', " + created + ")");
        db.exec("CREATE UNIQUE INDEX IF NOT EXISTS ux_doc_tag_company_name ON doc_tag(company_id, lower(name))");
        db.exec("CREATE TABLE IF NOT EXISTS doc_tag_link ("
                + "doc_id INTEGER NOT NULL REFERENCES doc_file(id) ON DELETE CASCADE, "
                + "tag_id INTEGER NOT NULL REFERENCES doc_tag(id) ON DELETE CASCADE, "
                + "PRIMARY KEY(doc_id, tag_id))");
        db.exec("CREATE INDEX IF NOT EXISTS ix_doc_tag_link_tag ON doc_tag_link(tag_id)");
    }

    /** Shared ponto-http collection (curl imports / requests) per company. */
    static void createHttpClientCollection(Db db) {
        String created = "crea TEXT NOT NULL DEFAULT to_char(now(), 'YYYY-MM-DD HH24:MI')";
        String company = "company_id INTEGER NOT NULL REFERENCES company(id)";
        db.exec("CREATE TABLE http_client_collection ("
                + company + " PRIMARY KEY, "
                + "blob TEXT NOT NULL DEFAULT '{}', "
                + "revision BIGINT NOT NULL DEFAULT 0, "
                + created + ", "
                + "upd TEXT NOT NULL DEFAULT to_char(now(), 'YYYY-MM-DD HH24:MI'))");
    }

    /**
     * The vault: one public-parameters row and one row per credential.
     *
     * Both tables hold ciphertext and counters only — {@code blob} and
     * {@code check_blob} are base64 of {@code iv ‖ ciphertext ‖ tag}. There is
     * deliberately no column for a password hint, a "last used" or an audit trail:
     * every extra column is a column a stolen dump would explain.
     *
     * {@code company_id} is the tag: plaintext on purpose, so the database can
     * count, filter and refuse orphans without ever reading a secret. The company
     * id is repeated inside the ciphertext and bound as AAD, so relabelling a row
     * is not enough to pass it off as another company's credential.
     */
    static void createVault(Db db) {
        String created = "crea TEXT NOT NULL DEFAULT to_char(now(), 'YYYY-MM-DD HH24:MI')";
        db.exec("CREATE TABLE vault_meta ("
                + "id INTEGER PRIMARY KEY CHECK (id = 1), "
                + "kdf TEXT NOT NULL DEFAULT 'PBKDF2-SHA256' CHECK (kdf = 'PBKDF2-SHA256'), "
                + "salt TEXT NOT NULL, "
                + "iterations INTEGER NOT NULL CHECK (iterations BETWEEN 100000 AND 5000000), "
                + "check_blob TEXT NOT NULL, " + created + ", "
                + "upd TEXT NOT NULL DEFAULT to_char(now(), 'YYYY-MM-DD HH24:MI'))");

        db.exec("CREATE TABLE vault_item ("
                + "id BIGSERIAL PRIMARY KEY, "
                + "company_id INTEGER NOT NULL REFERENCES company(id), "
                + "blob TEXT NOT NULL, "
                + "revision INTEGER NOT NULL DEFAULT 1 CHECK (revision > 0), "
                + created + ", "
                + "upd TEXT NOT NULL DEFAULT to_char(now(), 'YYYY-MM-DD HH24:MI'))");
        db.exec("CREATE INDEX ix_vault_item_company ON vault_item(company_id, upd)");
        db.exec("CREATE INDEX ix_vault_item_upd ON vault_item(upd)");

        // A credential belongs to the company that sealed it: moving a row would
        // break the AAD binding, so the database refuses the move outright.
        db.exec("CREATE OR REPLACE FUNCTION check_vault_item_company() RETURNS trigger AS $$ "
                + "BEGIN "
                + "IF NEW.company_id != OLD.company_id "
                + "THEN RAISE EXCEPTION 'credential não pode move entre companies'; END IF; "
                + "RETURN NEW; END $$ LANGUAGE plpgsql");
        db.exec("CREATE TRIGGER trg_vault_item_company BEFORE UPDATE ON vault_item "
                + "FOR EACH ROW EXECUTE FUNCTION check_vault_item_company()");
    }

    static void seedKanbanColumns(Db db, int companyId) {
        try (var q = db.conn().prepareStatement("SELECT count(*) FROM kanban_column WHERE company_id=?")) {
            q.setInt(1, companyId);
            try (var rs = q.executeQuery()) {
                if (rs.next() && rs.getInt(1) > 0) return;
            }
        } catch (SQLException e) { throw new Problema("migração: " + e.getMessage()); }
        String[] names = { "A fazer", "Em andamento", "Feito" };
        try (var q = db.conn().prepareStatement(
                "INSERT INTO kanban_column(name, position, company_id) VALUES(?,?,?)")) {
            for (int i = 0; i < names.length; i++) {
                q.setString(1, names[i]);
                q.setInt(2, i);
                q.setInt(3, companyId);
                q.executeUpdate();
            }
        } catch (SQLException e) { throw new Problema("migração: " + e.getMessage()); }
    }
}
