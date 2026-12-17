package ponto.domain.model;

import ponto.bootstrap.PontoApplication;
import ponto.application.port.in.timesheet.RegisterEntryUseCase;
import ponto.application.port.in.timesheet.UpdateEntryUseCase;
import ponto.domain.model.common.Str;
import ponto.adapter.out.ai.Assist;
import ponto.adapter.out.persistence.Db;
import ponto.adapter.out.persistence.Migrations;
import ponto.TestDb;
import ponto.domain.model.common.Str;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.URI;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class DiarioTest {
    @TempDir Path dir;

    @Test void snapshotAggregatesAndDigestUpsertsPerCompanyDay() {
        try (Db db = TestDb.open(dir)) {
            PontoApplication s = new PontoApplication(db);
            // Notes/cards are stamped with now(); diary filters by that day.
            LocalDate dia = LocalDate.now();
            s.registerEntry().execute(new RegisterEntryUseCase.Command(dia, LocalTime.of(9, 0), LocalTime.of(12, 0), "manhã", false, false, false));
            s.createNote().execute("Ideia", "corpo da nota");
            int col = s.getKanbanBoard().columns().getFirst().id();
            s.createKanbanCard().execute("Cartão diário", "fazer", col);

            Map<String, Object> snap = s.getDailySnapshot().execute(dia);
            assertEquals(Str.d(dia), snap.get("dia"));
            @SuppressWarnings("unchecked")
            List<?> entries = (List<?>) snap.get("entries");
            @SuppressWarnings("unchecked")
            List<?> notes = (List<?>) snap.get("notes");
            @SuppressWarnings("unchecked")
            List<?> cards = (List<?>) snap.get("kanbanCards");
            @SuppressWarnings("unchecked")
            Map<String, Object> charts = (Map<String, Object>) snap.get("charts");
            assertEquals(1, entries.size());
            assertFalse(notes.isEmpty());
            assertFalse(cards.isEmpty());
            assertEquals(180L, ((Number) charts.get("dayMins")).longValue());
            assertNull(snap.get("digest"));

            Assist off = new Assist(URI.create("http://127.0.0.1:9"), "qwen2.5:0.5b", false);
            var dig = s.generateDailyDigest().execute(dia, off);
            assertEquals("fallback", dig.model());
            assertFalse(dig.summary().isBlank());

            Map<String, Object> again = s.getDailySnapshot().execute(dia);
            assertNotNull(again.get("digest"));
            @SuppressWarnings("unchecked")
            Map<String, Object> saved = (Map<String, Object>) again.get("digest");
            assertEquals(dig.summary(), saved.get("summary"));

            // regenerate overwrites
            var second = s.generateDailyDigest().execute(dia, off);
            assertEquals("fallback", second.model());
        }
    }

    @Test void schemaUpgradeFromV5CreatesDayDigest() throws Exception {
        String url = TestDb.freshUrl();
        // Build a genuinely v5-shaped DB: full current schema, then remove what v6+ add
        // and roll the recorded version back. Leaving the newer tables behind
        // would make the upgrade "pass" by skipping them.
        try (Db db = Db.open(dir, url)) {
            assertEquals(Migrations.VERSION, db.migrationVersion());
            assertTrue(db.hasTable("day_digest"));
            db.exec("DROP TABLE day_digest");
            db.exec("DROP TABLE kanban_activity");
            db.exec("DROP TABLE vault_item");
            db.exec("DROP TABLE vault_meta");
            db.exec("DROP TABLE http_client_collection");
            db.exec("UPDATE schema_migrations SET version = 5");
            assertEquals(5, db.migrationVersion());
            assertFalse(db.hasTable("day_digest"));
        }
        try (Db db = Db.open(dir, url)) {
            // Steps: v6 day_digest, v7 vault, v8 kanban_activity, v9 http_client_collection, v10 facts_hash.
            assertEquals(Migrations.VERSION, db.migrationVersion());
            assertTrue(db.hasTable("day_digest"));
            assertTrue(db.hasTable("vault_meta"));
            assertTrue(db.hasTable("vault_item"));
            assertTrue(db.hasTable("http_client_collection"));
            PontoApplication s = new PontoApplication(db);
            var dig = s.generateDailyDigest().execute(LocalDate.of(2026, 1, 2),
                    new Assist(URI.create("http://127.0.0.1:9"), "x", false));
            assertNotNull(dig.summary());
        }
    }

    /** A slow model must never hold the day: punches land while it thinks (A1). */
    @Test void slowAiDoesNotBlockPunchRegistration() throws Exception {
        try (Db db = TestDb.open(dir)) {
            PontoApplication s = new PontoApplication(db);
            LocalDate dia = LocalDate.now();

            // A local "Ollama" that answers only after a delay.
            var server = com.sun.net.httpserver.HttpServer.create(
                    new java.net.InetSocketAddress("127.0.0.1", 0), 0);
            String modelJson = "{\"response\":\"{\\\"summary\\\":\\\"resumo da captura\\\",\\\"bullets\\\":[\\\"fato\\\"]}\"}";
            server.createContext("/api/tags", ex -> {
                byte[] out = "{\"models\":[{\"name\":\"qwen2.5:0.5b\"}]}".getBytes();
                ex.sendResponseHeaders(200, out.length);
                ex.getResponseBody().write(out);
                ex.close();
            });
            server.createContext("/api/generate", ex -> {
                try { Thread.sleep(1500); } catch (InterruptedException ignored) { }
                byte[] out = modelJson.getBytes();
                ex.sendResponseHeaders(200, out.length);
                ex.getResponseBody().write(out);
                ex.close();
            });
            server.start();
            try {
                String base = "http://127.0.0.1:" + server.getAddress().getPort();
                Assist ai = new Assist(URI.create(base), "qwen2.5:0.5b", true);

                Thread resumo = new Thread(() -> { s.generateDailyDigest().execute(dia, ai); });
                resumo.start();

                // Give the digest thread a moment to enter the model call.
                Thread.sleep(200);

                // A punch while Ollama is thinking must complete promptly.
                long t0 = System.currentTimeMillis();
                s.registerEntry().execute(new RegisterEntryUseCase.Command(dia, LocalTime.of(9, 0), LocalTime.of(10, 0), "durante o resumo", false, false, false));
                long punchMs = System.currentTimeMillis() - t0;
                assertTrue(punchMs < 2000, "punch blocked by AI call: " + punchMs + "ms");

                resumo.join(5000);
                assertFalse(resumo.isAlive(), "digest thread did not finish");
            } finally {
                server.stop(0);
            }
        }
    }

    /** The stored digest preserves the facts of the moment it was computed. */
    @Test void digestPersistsFactsHash() {
        try (Db db = TestDb.open(dir)) {
            PontoApplication s = new PontoApplication(db);
            LocalDate dia = LocalDate.now();
            s.registerEntry().execute(new RegisterEntryUseCase.Command(dia, LocalTime.of(9, 0), LocalTime.of(12, 0), " manhã", false, false, false));
            Assist off = new Assist(URI.create("http://127.0.0.1:9"), "qwen2.5:0.5b", false);
            var dig = s.generateDailyDigest().execute(dia, off);
            assertFalse(dig.facts().isBlank());

            Map<String, Object> again = s.getDailySnapshot().execute(dia);
            @SuppressWarnings("unchecked")
            Map<String, Object> saved = (Map<String, Object>) again.get("digest");
            assertNotNull(saved);
            assertEquals(dig.facts(), saved.get("facts"));
            String hash = (String) saved.get("factsHash");
            assertNotNull(hash);
            assertFalse(hash.isBlank());
            // The hash must be the SHA-256 of the stored facts (64 hex chars).
            assertEquals(64, hash.length());
        }
    }
}
