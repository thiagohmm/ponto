package ponto.tools.http.application.usecase;

import ponto.tools.http.application.port.in.RunCollectionUseCase;
import ponto.tools.http.application.port.in.SendHttpRequestUseCase;
import ponto.tools.http.application.port.out.JsonPort;
import ponto.tools.http.domain.DeclarativeTests;
import ponto.tools.http.domain.HttpModels;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Executes the items of a folder in order (Fase 3). Reuses
 * {@link SendHttpRequestUseCase} for each request, evaluates the declarative
 * tests server-side ({@link DeclarativeTests}) and threads response
 * extractions into the variables visible to the next items.
 */
public final class CollectionRunnerInteractor implements RunCollectionUseCase {

    private final ponto.tools.http.application.port.out.CollectionStorePort store;
    private final SendHttpRequestUseCase send;
    private final ponto.tools.http.application.port.in.ManageKeychainSecretUseCase secrets;
    private final JsonPort json;

    private final Object lock = new Object();
    private RunState state = RunState.idle();
    private final AtomicBoolean cancelRequested = new AtomicBoolean(false);
    private volatile String activeRequestId;
    private Thread worker;

    public CollectionRunnerInteractor(ponto.tools.http.application.port.out.CollectionStorePort store,
                                      SendHttpRequestUseCase send,
                                      ponto.tools.http.application.port.in.ManageKeychainSecretUseCase secrets,
                                      JsonPort json) {
        this.store = store;
        this.send = send;
        this.secrets = secrets;
        this.json = json;
    }

    @Override
    public void start(StartCommand cmd) {
        synchronized (lock) {
            if (state.running()) throw new IllegalArgumentException("Um run já está em andamento.");
            cancelRequested.set(false);
            state = new RunState(true, cmd.folderId(), null, 0, 0, null, List.of());
        }
        worker = new Thread(() -> run(cmd), "collection-runner");
        worker.setDaemon(true);
        worker.start();
    }

    @Override
    public boolean cancel() {
        cancelRequested.set(true);
        String rid = activeRequestId;
        if (rid != null) send.cancel(rid);
        return true;
    }

    @Override
    public RunState state() {
        synchronized (lock) { return state; }
    }

    @SuppressWarnings("unchecked")
    private void run(StartCommand cmd) {
        try {
            Map<String, Object> collection = store.load();
            List<Map<String, Object>> folders = asMaps(collection.get("folders"));
            String folderName = null;
            for (Map<String, Object> f : folders) {
                if (cmd.folderId() != null && cmd.folderId().equals(str(f.get("id")))) {
                    folderName = str(f.get("name"));
                    break;
                }
            }
            List<Map<String, Object>> allItems = asMaps(collection.get("items"));
            List<Map<String, Object>> items = new ArrayList<>();
            for (Map<String, Object> it : allItems) {
                String fid = str(it.get("folderId"));
                boolean inFolder = cmd.folderId() == null || cmd.folderId().isBlank()
                        ? fid == null || fid.isBlank()
                        : cmd.folderId().equals(fid);
                if (inFolder) items.add(it);
            }

            // base variables: collection < environment
            Map<String, String> vars = new LinkedHashMap<>();
            asStrings(collection.get("collectionVariables")).forEach(vars::put);
            List<Map<String, Object>> envs = asMaps(collection.get("environments"));
            String envId = cmd.environmentId() == null || cmd.environmentId().isBlank()
                    ? str(collection.get("activeEnvironmentId")) : cmd.environmentId();
            for (Map<String, Object> e : envs) {
                if (envId != null && envId.equals(str(e.get("id")))) {
                    asStrings(e.get("variables")).forEach(vars::put);
                    break;
                }
            }

            synchronized (lock) {
                state = new RunState(true, cmd.folderId(), folderName, items.size(), 0, null, List.of());
            }

            List<ItemResult> results = new ArrayList<>();
            boolean failed = false;
            String cookieJarId = envId != null && !envId.isBlank() ? "env:" + envId : null;
            for (int i = 0; i < items.size(); i++) {
                if (cancelRequested.get()) break;
                Map<String, Object> item = items.get(i);
                String itemId = str(item.get("id"));
                String name = str(item.get("name"));
                if (name == null || name.isBlank()) name = str(item.get("method")) + " " + str(item.get("url"));
                String requestId = "run_" + (itemId == null ? String.valueOf(i) : itemId);
                activeRequestId = requestId;

                synchronized (lock) {
                    state = new RunState(true, cmd.folderId(), folderName, items.size(), i + 1, null, List.copyOf(results));
                }

                ItemResult ir;
                try {
                    ir = runItem(item, vars, requestId, cookieJarId);
                } catch (Exception e) {
                    ir = new ItemResult(itemId, name, 0, 0,
                            e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage(),
                            List.of(), Map.of(), summaryOf(item));
                    failed = true;
                }
                results.add(ir);
                if (ir.extracted() != null) vars.putAll(ir.extracted());

                synchronized (lock) {
                    state = new RunState(true, cmd.folderId(), folderName, items.size(), i + 1, null, List.copyOf(results));
                }

                boolean itemFailed = ir.error() != null || ir.tests().stream()
                        .anyMatch(t -> t.enabled() && Boolean.FALSE.equals(t.pass()));
                if (itemFailed) failed = true;
                if (cmd.stopOnFailure() && itemFailed) break;
                if (cmd.delayMs() > 0 && i < items.size() - 1 && !cancelRequested.get()) {
                    try { Thread.sleep(Math.min(cmd.delayMs(), 5000)); } catch (InterruptedException e) { break; }
                }
            }

            synchronized (lock) {
                state = new RunState(false, cmd.folderId(), folderName, items.size(), state.index(),
                        cancelRequested.get() ? "Cancelado pelo usuário." : null, List.copyOf(results));
            }
        } catch (Exception e) {
            synchronized (lock) {
                state = new RunState(false, cmd.folderId(), state.folderName(), state.total(), state.index(),
                        e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage(),
                        List.copyOf(state.results()));
            }
        } finally {
            activeRequestId = null;
        }
    }

    private ItemResult runItem(Map<String, Object> item, Map<String, String> vars, String requestId, String cookieJarId) {
        String itemId = str(item.get("id"));
        String name = str(item.get("name"));
        if (name == null || name.isBlank()) name = summaryOf(item);

        // effective variables for this item: base + item vars (secrets excluded)
        Map<String, String> itemVars = ItemRequestFactory.effectiveVars(item, vars);

        List<HttpModels.Extract> extracts = new ArrayList<>();
        for (Map<String, Object> e : asMaps(item.get("extracts"))) {
            String var = ItemRequestFactory.interpolate(str(e.get("var")), itemVars);
            if (var == null || var.isBlank()) continue;
            Boolean enabled = e.get("enabled") == null ? Boolean.TRUE : asBool(e.get("enabled"));
            if (enabled != null && !enabled) continue;
            extracts.add(new HttpModels.Extract(var, str(e.get("kind")),
                    ItemRequestFactory.interpolate(str(e.get("path")), itemVars)));
        }

        List<DeclarativeTests.TestSpec> tests = new ArrayList<>();
        for (Map<String, Object> t : asMaps(item.get("tests"))) {
            tests.add(new DeclarativeTests.TestSpec(
                    str(t.get("id")), str(t.get("target")), str(t.get("op")), str(t.get("expected")),
                    str(t.get("header")), str(t.get("path")),
                    t.get("enabled") == null ? null : asBool(t.get("enabled"))));
        }

        // OAuth2 connection keeps the same id the UI used to connect ("req_<itemId>").
        String oauthConnectionKey = itemId == null ? null : "req_" + itemId;

        SendHttpRequestUseCase.SendResult sr = send.execute(ItemRequestFactory.toCommand(
                item, itemVars, requestId, cookieJarId, oauthConnectionKey, null, null, extracts));

        HttpModels.HttpResponse res = sr.response();
        List<DeclarativeTests.TestResult> testResults = DeclarativeTests.runAll(tests, res,
                text -> JsonPort.safeParse(json, text));
        return new ItemResult(itemId, name, res.status(), res.elapsedMs(), res.error(),
                testResults, sr.extracted(), summaryOf(item));
    }

    static String interpolate(String text, Map<String, String> vars) {
        return ItemRequestFactory.interpolate(text, vars);
    }

    private static String summaryOf(Map<String, Object> item) {
        return ItemRequestFactory.summaryOf(item);
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> asMaps(Object o) {
        return ItemRequestFactory.asMaps(o);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, String> asStrings(Object o) {
        return ItemRequestFactory.asStrings(o);
    }

    private static String str(Object o) {
        return ItemRequestFactory.str(o);
    }

    private static Boolean asBool(Object o) {
        return ItemRequestFactory.asBool(o);
    }
}
