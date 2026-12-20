package ponto.tools.http.application.usecase.monitoring;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import ponto.tools.http.adapter.out.serde.JacksonJson;
import ponto.tools.http.adapter.out.storage.MonitorStore;
import ponto.tools.http.application.port.in.ManageMonitorsUseCase;
import ponto.tools.http.application.port.in.ManageMonitorsUseCase.MonitorCommand;
import ponto.tools.http.application.port.in.SendHttpRequestUseCase;
import ponto.tools.http.application.port.out.CollectionStorePort;
import ponto.tools.http.domain.HttpModels;
import ponto.tools.http.domain.MonitorModels;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Testes determinísticos do cenário crítico: 1 monitor com intervalo 5s e timeout 30s
 * em execução (bloqueado por latch), enquanto o usuário altera a URL, dispara execução
 * manual, pausa, retoma e deleta o monitor — com outros monitores concorrentes.
 *
 * Não usa sleeps para sincronização: usa latches e polling com deadline.
 */
class MonitorLifecycleStressTest {

    // —— Fakes ——

    static final class FakeSend implements SendHttpRequestUseCase {
        final AtomicInteger calls = new AtomicInteger();
        final Set<String> cancels = ConcurrentHashMap.newKeySet();
        /** Quando true, toda execução bloqueia até {@code release}. */
        volatile boolean blocking = false;
        volatile CountDownLatch started = new CountDownLatch(1);
        volatile CountDownLatch release = new CountDownLatch(1);

        void blockAll() {
            this.blocking = true;
            this.started = new CountDownLatch(1);
            this.release = new CountDownLatch(1);
        }

        void releaseBlocked() {
            this.blocking = false;
            this.release.countDown();
        }

        @Override
        public SendResult execute(SendCommand cmd) {
            calls.incrementAndGet();
            if (blocking) {
                started.countDown();
                try {
                    release.await(30, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            var res = new HttpModels.HttpResponse(200, "OK", List.of(), "{}",
                    false, "application/json", 10, null);
            return new SendResult(res, cmd.url(), null, 8 * 1024 * 1024, null, null);
        }

        @Override public long defaultMaxBytes() { return 8 * 1024 * 1024; }

        @Override public boolean cancel(String requestId) { cancels.add(requestId); return true; }
    }

    static final class FakeCollectionTwoItems implements CollectionStorePort {
        final Map<String, Object> data;

        FakeCollectionTwoItems(String itemId1, String url1, String itemId2, String url2) {
            Map<String, Object> item1 = new LinkedHashMap<>();
            item1.put("id", itemId1);
            item1.put("name", "Teste");
            item1.put("method", "GET");
            item1.put("url", url1);
            item1.put("headers", List.of());
            item1.put("bodyMode", "none");
            item1.put("vars", Map.of());
            item1.put("secretVars", List.of());
            Map<String, Object> item2 = new LinkedHashMap<>(item1);
            item2.put("id", itemId2);
            item2.put("name", "Teste 2");
            item2.put("url", url2);
            Map<String, Object> root = new LinkedHashMap<>();
            root.put("items", List.of(item1, item2));
            root.put("environments", List.of());
            root.put("collectionVariables", Map.of());
            root.put("activeEnvironmentId", null);
            this.data = root;
        }

        @Override public Path path() { return Path.of("/tmp/fake-collection.json"); }
        @Override public long revision() { return 1L; }
        @Override public Map<String, Object> load() { return data; }
        @Override public Map<String, Object> save(Map<String, Object> d) { return d; }
    }

    // —— Fixture ——

    @TempDir Path dir;

    MonitorStore store;
    FakeSend send;
    MonitorSchedulerInteractor scheduler;

    static final String ITEM_ID = "item-1";
    static final String ITEM_ID_2 = "item-2";

    @BeforeEach
    void setUp() {
        store = new MonitorStore(dir.resolve("monitors.json"));
        send = new FakeSend();
        scheduler = new MonitorSchedulerInteractor(
                store,
                new MonitorRequestRunner(new FakeCollectionTwoItems(ITEM_ID, "https://example.com/api",
                        ITEM_ID_2, "https://example.com/v2"), send, new JacksonJson()),
                send,
                System::currentTimeMillis,
                50L,
                2_000L);
        scheduler.start();
    }

    @AfterEach
    void tearDown() {
        if (scheduler != null) scheduler.stop();
    }

    private static MonitorCommand cmd(String name, String itemId, int interval, int timeout) {
        return new MonitorCommand(name, itemId, null, interval, timeout, 200, 0L, 2, "", null, false);
    }

    private Map<String, Object> readFile() throws IOException {
        return store.load();
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> historyEntries(Map<String, Object> data) {
        Object h = data.get("history");
        return h instanceof List ? (List<Map<String, Object>>) h : List.of();
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> monitorEntries(Map<String, Object> data) {
        Object m = data.get("monitors");
        return m instanceof List ? (List<Map<String, Object>>) m : List.of();
    }

    // —— Testes ——

    @Test
    void updateDuringExecutionDiscardsStaleResultAndDoesNotDuplicateRuns() throws Exception {
        // 1. Cria monitor com execução bloqueada
        send.blockAll();
        Map<String, Object> view = scheduler.create(cmd("Alvo", ITEM_ID, 5, 30));
        String id = (String) view.get("id");
        assertTrue(send.started.await(5, TimeUnit.SECONDS), "execução deve iniciar");

        // 2. Altera a URL (itemId) durante a execução — invalida o resultado em voo
        Map<String, Object> updated = scheduler.update(id, cmd("Alvo", ITEM_ID_2, 5, 30));
        assertNotNull(updated);
        assertEquals(ITEM_ID_2, updated.get("itemId"));

        // 3. Release — o resultado em voo deve ser descartado (stale)
        send.releaseBlocked();

        // 4. Aguarda a execução stale terminar e a execução re-armada iniciar
        assertTrue(waitUntil(() -> send.calls.get() >= 2, 15_000),
                "execução re-armada deve ocorrer");

        // 5. A execução stale não deve ter gravado histórico — apenas a re-armada
        Map<String, Object> history = scheduler.history(id, 50);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> runs = (List<Map<String, Object>>) history.get("runs");
        assertEquals(1, runs.size(), "apenas a execução re-armada deve gravar histórico");
        assertEquals("HEALTHY", runs.get(0).get("stateAfter"));
    }

    @Test
    void pauseResumeDeleteDuringExecutionLeavesNoOrphanWrites() throws Exception {
        // 1. Cria monitor com execução bloqueada
        send.blockAll();
        Map<String, Object> view = scheduler.create(cmd("Alvo", ITEM_ID, 5, 30));
        String id = (String) view.get("id");
        String rid = "monitor_" + id;
        assertTrue(send.started.await(5, TimeUnit.SECONDS), "execução deve iniciar");

        // 2. Altera a URL
        scheduler.update(id, cmd("Alvo", ITEM_ID_2, 5, 30));

        // 3. Execução manual — já está em voo (wasRunning=true) — não deve lançar segunda execução
        Map<String, Object> manual = scheduler.runNow(id);
        assertNotNull(manual);
        assertEquals(false, manual.get("queued"), "já em execução — não deve enfileirar");

        // 4. Pausa — cancela a requisição em voo
        Map<String, Object> paused = scheduler.setPaused(id, true);
        assertEquals("PAUSED", paused.get("state"));
        assertTrue(send.cancels.contains(rid), "execução em voo deve ser cancelada ao pausar");

        // 5. Retoma
        Map<String, Object> resumed = scheduler.setPaused(id, false);
        assertNotEquals("PAUSED", resumed.get("state"));

        // 6. Deleta antes da resposta chegar
        assertTrue(scheduler.delete(id), "delete deve ter sucesso");
        assertNull(scheduler.get(id), "monitor não deve existir após delete");

        // 7. Release — o resultado em voo chega e deve ser descartado
        send.releaseBlocked();
        assertTrue(waitUntil(() -> {
            try {
                return monitorEntries(readFile()).stream().noneMatch(m -> id.equals(m.get("id")));
            } catch (IOException e) { return false; }
        }, 5_000), "monitor não deve reaparecer no arquivo");

        // 8. Nenhum histórico para o monitor deletado (via arquivo — ground truth)
        assertTrue(historyEntries(readFile()).stream().noneMatch(h -> id.equals(h.get("monitorId"))),
                "histórico não deve existir após delete");

        // 9. O monitor não deve ter executado de novo após a deleção
        assertEquals(1, send.calls.get(), "execução em voo não deve gerar segunda execução");
    }

    @Test
    void pauseResumeThenCompletionRecordsConsistentHistoryState() throws Exception {
        // 1. Cria monitor com execução bloqueada
        send.blockAll();
        Map<String, Object> view = scheduler.create(cmd("Alvo", ITEM_ID, 60, 30));
        String id = (String) view.get("id");
        assertTrue(send.started.await(5, TimeUnit.SECONDS), "execução deve iniciar");

        // 2. Pausa e retoma durante a execução
        scheduler.setPaused(id, true);
        scheduler.setPaused(id, false);

        // 3. Release — a execução em voo completa
        send.releaseBlocked();
        assertTrue(waitUntil(() -> {
            Map<String, Object> v = scheduler.get(id);
            return v != null && !(Boolean) v.get("running");
        }, 5_000), "execução deve terminar");

        // 4. O estado persistido deve ser o do monitor atual (não PAUSED fictício)
        Map<String, Object> after = scheduler.get(id);
        assertNotNull(after);
        assertNotEquals("PAUSED", after.get("state"));

        // 5. A entrada de histórico deve refletir o estado atual do monitor
        Map<String, Object> history = scheduler.history(id, 10);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> runs = (List<Map<String, Object>>) history.get("runs");
        assertFalse(runs.isEmpty(), "histórico deve ter a execução");
        Map<String, Object> last = runs.get(runs.size() - 1);
        assertEquals(after.get("state"), last.get("stateAfter"),
                "stateAfter do histórico deve refletir o estado atual do monitor");
    }

    @Test
    void stopStartRecreatesPoolAndDoesNotResurrectDeletedMonitor() throws Exception {
        // 1. Cria monitor com execução bloqueada
        send.blockAll();
        Map<String, Object> view = scheduler.create(cmd("Alvo", ITEM_ID, 60, 30));
        String id = (String) view.get("id");
        assertTrue(send.started.await(5, TimeUnit.SECONDS), "execução deve iniciar");

        // 2. Pausa e deleta
        scheduler.setPaused(id, true);
        assertTrue(scheduler.delete(id));
        send.releaseBlocked();

        // 3. stop() seguido de start() no mesmo instance
        scheduler.stop();
        scheduler.start();

        // 4. Pool deve estar funcional: cria novo monitor — a primeira execução deve ocorrer
        Map<String, Object> novo = scheduler.create(cmd("Novo", ITEM_ID, 60, 30));
        assertNotNull(novo);
        assertEquals("Novo", novo.get("name"));
        assertTrue(waitUntil(() -> send.calls.get() >= 2, 10_000),
                "execução do novo monitor deve ocorrer após o restart");

        // 5. O monitor deletado não deve reaparecer
        assertNull(scheduler.get(id));

        // 6. stop() deve ser idempotente
        scheduler.stop();
        scheduler.stop();
    }

    @Test
    void hundredOtherMonitorsDoNotResurrectDeletedTarget() throws Exception {
        // 1. Cria o alvo primeiro — com execução bloqueada
        send.blockAll();
        Map<String, Object> view = scheduler.create(cmd("Alvo", ITEM_ID, 5, 30));
        String id = (String) view.get("id");
        assertTrue(send.started.await(10, TimeUnit.SECONDS), "execução do alvo deve iniciar");

        // 2. 100 monitores concorrentes (bloqueados no mesmo latch)
        List<String> others = new ArrayList<>();
        for (int i = 0; i < 100; i++) {
            Map<String, Object> v = scheduler.create(cmd("Other" + i, ITEM_ID, 60, 30));
            others.add((String) v.get("id"));
        }

        // 3. Altera URL, manual, pausa, retoma, deleta
        scheduler.update(id, cmd("Alvo", ITEM_ID_2, 5, 30));
        scheduler.runNow(id);
        scheduler.setPaused(id, true);
        scheduler.setPaused(id, false);
        assertTrue(scheduler.delete(id), "delete deve ter sucesso");

        // 4. Release — tudo destrava
        send.releaseBlocked();

        // 5. Aguarda as execuções terminarem (100 outros + alvo)
        assertTrue(waitUntil(() -> send.calls.get() >= 101, 15_000),
                "execuções dos 100 monitores + alvo devem ocorrer");

        // 6. Alvo nunca deve reaparecer nem gravar histórico
        assertNull(scheduler.get(id));
        Map<String, Object> data = readFile();
        assertTrue(monitorEntries(data).stream().noneMatch(m -> id.equals(m.get("id"))),
                "alvo não deve reaparecer");
        assertTrue(historyEntries(data).stream().noneMatch(h -> id.equals(h.get("monitorId"))),
                "histórico do alvo não deve existir");

        // 7. Os 100 outros monitores devem persistir
        assertEquals(100, monitorEntries(data).size(), "os 100 monitores devem persistir");

        // 8. O limite global não deve ser excedido
        int running = 0;
        for (Map<String, Object> v : scheduler.list()) {
            if (Boolean.TRUE.equals(v.get("running"))) running++;
        }
        assertTrue(running <= 3, "running deve respeitar o limite global (3)");
    }

    // —— helpers ——

    @FunctionalInterface
    private interface Condition { boolean test(); }

    private static boolean waitUntil(Condition condition, long timeoutMs) {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            try {
                if (condition.test()) return true;
            } catch (Exception ignored) { }
            try { Thread.sleep(25); } catch (InterruptedException e) { return false; }
        }
        return false;
    }
}
