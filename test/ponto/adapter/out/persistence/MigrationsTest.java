package ponto.adapter.out.persistence;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import ponto.TestDb;
import ponto.adapter.out.persistence.Db;
import ponto.adapter.out.persistence.Migrations;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Migration chain around v16: the kanban card gains the optional {@code due}
 * column without touching anything else, and the chain keeps walking instead
 * of stamping the final version halfway through.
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
            assertFalse(columnExists(db, "due"));
            cardId = insertCard(db, "Cartão antigo");
            db.exec("UPDATE schema_migrations SET version = 15");
            assertEquals(15, db.migrationVersion());
        }
        try (Db db = Db.open(dir, url)) {
            assertEquals(Migrations.VERSION, db.migrationVersion(), "a cadeia v15 -> v16 -> v17 roda até o fim");
            assertTrue(db.hasTable("monitor")); assertTrue(db.hasTable("monitor_run"));
            assertTrue(columnExists(db, "due"));
            assertEquals("", cardDue(db, cardId), "cartão existente ganha due vazio (DEFAULT)");
            assertEquals("Cartão antigo", cardTitle(db, cardId), "dados preservados pela migração");
            // Idempotente: ADD COLUMN IF NOT EXISTS — reabrir não refaz nada.
            try (Db again = Db.open(dir, url)) {
                assertEquals(Migrations.VERSION, again.migrationVersion());
                assertTrue(columnExists(again, "due"));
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
            assertEquals(Migrations.VERSION, db.migrationVersion(), "v14 -> v15 -> v16 -> v17 sem pulos");
            assertTrue(db.hasTable("doc_file"));
            assertTrue(db.hasTable("doc_tag"));
            assertTrue(db.hasTable("doc_tag_link"));
            assertTrue(columnExists(db, "due"));
        }
    }

    private static boolean columnExists(Db db, String column) {
        return db.transaction(() -> {
            try (var q = db.conn().prepareStatement(
                    "SELECT 1 FROM information_schema.columns "
                            + "WHERE table_schema = current_schema() AND table_name = 'kanban_card' AND column_name = ?")) {
                q.setString(1, column);
                try (var rs = q.executeQuery()) { return rs.next(); }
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
}