package ponto.adapter.out.persistence;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import ponto.TestDb;
import ponto.adapter.out.persistence.Db;
import ponto.adapter.out.persistence.Migrations;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Migration chain around v16/v17: the kanban card gains the optional {@code due}
 * column and the company gains {@code bank_period}, without touching anything
 * else, and the chain keeps walking instead of stamping the final version
 * halfway through.
 */
class MigrationsTest {
    @TempDir Path dir;

    @Test void schemaUpgradeFromV15AddsCardDueAndKeepsData() throws Exception {
        String url = TestDb.freshUrl();
        // Banco na forma v15: sem a coluna due, um cartão já gravado, versão 15.
        int cardId;
        try (Db db = Db.open(dir, url)) {
            assertEquals(Migrations.VERSION, db.migrationVersion());
            db.exec("ALTER TABLE kanban_card DROP COLUMN due");
            assertFalse(columnExists(db, "kanban_card", "due"));
            cardId = insertCard(db, "Cartão antigo");
            db.exec("UPDATE schema_migrations SET version = 15");
            assertEquals(15, db.migrationVersion());
        }
        try (Db db = Db.open(dir, url)) {
            assertEquals(Migrations.VERSION, db.migrationVersion(), "a cadeia v15 -> ... roda até o fim");
            assertTrue(columnExists(db, "kanban_card", "due"));
            assertTrue(columnExists(db, "company", "bank_period"), "empresa ganha o período do banco");
            assertEquals("continuous", bankPeriod(db), "empresas existentes ficam contínuas (DEFAULT)");
            assertEquals("", cardDue(db, cardId), "cartão existente ganha due vazio (DEFAULT)");
            assertEquals("Cartão antigo", cardTitle(db, cardId), "dados preservados pela migração");
            // Idempotente: ADD COLUMN IF NOT EXISTS — reabrir não refaz nada.
            try (Db again = Db.open(dir, url)) {
                assertEquals(Migrations.VERSION, again.migrationVersion());
                assertTrue(columnExists(again, "kanban_card", "due"));
            }
        }
    }

    @Test void schemaUpgradeFromV18AddsCardProjectWithBackfill() throws Exception {
        String url = TestDb.freshUrl();
        // Banco na forma v18: sem a coluna project, cartões já gravados, versão 18.
        int raptorId;
        int upperId;
        int otherId;
        try (Db db = Db.open(dir, url)) {
            assertEquals(Migrations.VERSION, db.migrationVersion());
            db.exec("ALTER TABLE kanban_card DROP COLUMN project");
            assertFalse(columnExists(db, "kanban_card", "project"));
            raptorId = insertCard(db, "Deploy Raptor");
            upperId = insertCard(db, "corrigir RAPTOR no api");
            otherId = insertCard(db, "Cartão antigo");
            db.exec("UPDATE schema_migrations SET version = 18");
            assertEquals(18, db.migrationVersion());
        }
        try (Db db = Db.open(dir, url)) {
            assertEquals(Migrations.VERSION, db.migrationVersion(), "a cadeia v18 -> v19 roda");
            assertTrue(columnExists(db, "kanban_card", "project"));
            assertEquals("raptor", cardProject(db, raptorId), "título com raptor (qualquer caixa) -> raptor");
            assertEquals("raptor", cardProject(db, upperId), "backfill é case-insensitive");
            assertEquals("tradenxt", cardProject(db, otherId), "demais cartões vão para tradenxt");
            assertEquals("Cartão antigo", cardTitle(db, otherId), "dados preservados pela migração");
            // Idempotente: reabrir não refaz nada e não reclassifica o que já foi editado.
            db.exec("UPDATE kanban_card SET project = 'meu-projeto' WHERE id = " + otherId);
            try (Db again = Db.open(dir, url)) {
                assertEquals(Migrations.VERSION, again.migrationVersion());
                assertTrue(columnExists(again, "kanban_card", "project"));
                assertEquals("meu-projeto", cardProject(again, otherId), "cartão já editado não é reclassificado");
            }
        }
    }

    @Test void schemaUpgradeFromV14WalksThroughDocumentsAndDue() throws Exception {
        String url = TestDb.freshUrl();
        // Banco na forma v14: sem as tabelas de documentos e sem a coluna due.
        try (Db db = Db.open(dir, url)) {
            db.exec("DROP TABLE doc_tag_link");
            db.exec("DROP TABLE doc_tag");
            db.exec("DROP TABLE doc_file");
            db.exec("ALTER TABLE kanban_card DROP COLUMN due");
            db.exec("UPDATE schema_migrations SET version = 14");
            assertEquals(14, db.migrationVersion());
        }
        try (Db db = Db.open(dir, url)) {
            assertEquals(Migrations.VERSION, db.migrationVersion(), "v14 -> ... -> v17 sem pulos");
            assertTrue(db.hasTable("doc_file"));
            assertTrue(db.hasTable("doc_tag"));
            assertTrue(db.hasTable("doc_tag_link"));
            assertTrue(columnExists(db, "kanban_card", "due"));
            assertTrue(columnExists(db, "company", "bank_period"));
        }
    }

    private static boolean columnExists(Db db, String table, String column) {
        return db.transaction(() -> {
            try (var q = db.conn().prepareStatement(
                    "SELECT 1 FROM information_schema.columns "
                            + "WHERE table_schema = current_schema() AND table_name = ? AND column_name = ?")) {
                q.setString(1, table);
                q.setString(2, column);
                try (var rs = q.executeQuery()) { return rs.next(); }
            } catch (java.sql.SQLException e) { throw new RuntimeException(e); }
        });
    }

    private static String bankPeriod(Db db) {
        return db.transaction(() -> {
            try (var q = db.conn().prepareStatement("SELECT bank_period FROM company ORDER BY id LIMIT 1")) {
                try (var rs = q.executeQuery()) { return rs.next() ? rs.getString(1) : null; }
            } catch (java.sql.SQLException e) { throw new RuntimeException(e); }
        });
    }

    private static int insertCard(Db db, String title) {
        return db.transaction(() -> {
            try (var q = db.conn().prepareStatement(
                    "INSERT INTO kanban_card(column_id, title, body, done, position, company_id) "
                            + "VALUES((SELECT MIN(id) FROM kanban_column WHERE company_id=?), ?, '', '', 0, ?)",
                    java.sql.Statement.RETURN_GENERATED_KEYS)) {
                int cid = db.company();
                q.setInt(1, cid);
                q.setString(2, title);
                q.setInt(3, cid);
                q.executeUpdate();
                try (var ks = q.getGeneratedKeys()) { return ks.next() ? ks.getInt(1) : 0; }
            } catch (java.sql.SQLException e) { throw new RuntimeException(e); }
        });
    }

    private static String cardDue(Db db, int cardId) {
        return db.transaction(() -> {
            try (var q = db.conn().prepareStatement("SELECT due FROM kanban_card WHERE id=?")) {
                q.setInt(1, cardId);
                try (var rs = q.executeQuery()) { return rs.next() ? rs.getString("due") : null; }
            } catch (java.sql.SQLException e) { throw new RuntimeException(e); }
        });
    }

    private static String cardTitle(Db db, int cardId) {
        return db.transaction(() -> {
            try (var q = db.conn().prepareStatement("SELECT title FROM kanban_card WHERE id=?")) {
                q.setInt(1, cardId);
                try (var rs = q.executeQuery()) { return rs.next() ? rs.getString("title") : null; }
            } catch (java.sql.SQLException e) { throw new RuntimeException(e); }
        });
    }

    private static String cardProject(Db db, int cardId) {
        return db.transaction(() -> {
            try (var q = db.conn().prepareStatement("SELECT project FROM kanban_card WHERE id=?")) {
                q.setInt(1, cardId);
                try (var rs = q.executeQuery()) { return rs.next() ? rs.getString("project") : null; }
            } catch (java.sql.SQLException e) { throw new RuntimeException(e); }
        });
    }
}