package ponto.tools.http.application.usecase;

import ponto.tools.http.application.port.in.RunCollectionUseCase;
import ponto.tools.http.application.port.in.SendHttpRequestUseCase;
import ponto.tools.http.application.port.out.JsonPort;
import ponto.tools.http.domain.DeclarativeTests;
import ponto.tools.http.domain.HttpModels;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Executes the items of a folder in order (Fase 3). Reuses
 * {@link SendHttpRequestUseCase} for each request, evaluates the declarative
 * tests server-side ({@link DeclarativeTests}) and threads response
 * extractions into the variables visible to the next items.
 */
public final class CollectionRunnerInteractor implements RunCollectionUseCase {

    private static final Pattern VAR_RE = Pattern.compile("\\{\\{\\s*([\\w.\\-]+)\\s*}}");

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
        Map<String, String> itemVars = new LinkedHashMap<>(vars);
        asStrings(item.get("vars")).forEach(itemVars::put);

        List<String> secretKeys = new ArrayList<>();
        for (Object k : list(item.get("secretVars"))) secretKeys.add(String.valueOf(k));

        String method = str(item.get("method"));
        if (method == null || method.isBlank()) method = "GET";
        String url = interpolate(str(item.get("url")), itemVars);
        List<HttpModels.Header> headers = new ArrayList<>();
        for (Map<String, Object> h : asMaps(item.get("headers"))) {
            Boolean enabled = h.get("enabled") == null ? Boolean.TRUE : asBool(h.get("enabled"));
            if (enabled == null || !enabled) continue;
            String hn = interpolate(str(h.get("name")), itemVars);
            if (hn == null || hn.isBlank()) continue;
            headers.add(new HttpModels.Header(hn, interpolate(str(h.get("value")), itemVars)));
        }
        String body = interpolate(bodyForSend(item, itemVars), itemVars);

        applyAuth(item, itemVars, headers);

        boolean followRedirects = item.get("followRedirects") == null || asBool(item.get("followRedirects"));
        long maxBytes = item.get("maxBytes") instanceof Number n ? n.longValue() : 0;

        List<HttpModels.Extract> extracts = new ArrayList<>();
        for (Map<String, Object> e : asMaps(item.get("extracts"))) {
            String var = interpolate(str(e.get("var")), itemVars);
            if (var == null || var.isBlank()) continue;
            Boolean enabled = e.get("enabled") == null ? Boolean.TRUE : asBool(e.get("enabled"));
            if (enabled != null && !enabled) continue;
            extracts.add(new HttpModels.Extract(var, str(e.get("kind")), interpolate(str(e.get("path")), itemVars)));
        }

        List<DeclarativeTests.TestSpec> tests = new ArrayList<>();
        for (Map<String, Object> t : asMaps(item.get("tests"))) {
            tests.add(new DeclarativeTests.TestSpec(
                    str(t.get("id")), str(t.get("target")), str(t.get("op")), str(t.get("expected")),
                    str(t.get("header")), str(t.get("path")),
                    t.get("enabled") == null ? null : asBool(t.get("enabled"))));
        }

        String oauthConnectionId = item.get("auth") instanceof Map<?, ?> auth
                && "oauth2".equalsIgnoreCase(String.valueOf(auth.get("type"))) && itemId != null
                ? "req_" + itemId.replaceFirst("[^A-Za-z0-9_-]", "_") : null;

        HttpModels.HttpExecutorTls tls = null;
        HttpModels.HttpExecutorProxy proxy = null;
        if (item.get("ssl") instanceof Map<?, ?> sslObj) {
            Map<String, Object> ssl = (Map<String, Object>) sslObj;
            String ts = str(ssl.get("trustStorePath"));
            String ks = str(ssl.get("keyStorePath"));
            boolean allowAll = Boolean.TRUE.equals(ssl.get("allowAllCertificates"));
            if (notBlank(ts) || notBlank(ks) || allowAll) {
                tls = new HttpModels.HttpExecutorTls(ts, str(ssl.get("trustStorePassword")),
                        ks, str(ssl.get("keyStorePassword")), allowAll);
            }
            Object pr = ssl.get("proxy");
            if (pr instanceof Map<?, ?> prObj) {
                Map<String, Object> pm = (Map<String, Object>) prObj;
                String host = str(pm.get("host"));
                if (notBlank(host)) {
                    proxy = new HttpModels.HttpExecutorProxy(host,
                            pm.get("port") instanceof Number n ? n.intValue() : 0,
                            str(pm.get("username")), str(pm.get("password")));
                }
            }
        }

        HttpModels.HttpExecutorAws aws = null;
        if (item.get("auth") instanceof Map<?, ?> authObj2) {
            Map<String, Object> auth2 = (Map<String, Object>) authObj2;
            if ("aws4".equalsIgnoreCase(String.valueOf(auth2.getOrDefault("type", "")))) {
                String akid = interpolate(str(auth2.get("accessKeyId")), itemVars);
                String secret = interpolate(str(auth2.get("secretAccessKey")), itemVars);
                if (notBlank(akid) && notBlank(secret)) {
                    aws = new HttpModels.HttpExecutorAws(akid, secret, str(auth2.get("sessionToken")),
                            str(auth2.get("region")), str(auth2.get("service")));
                }
            }
        }

        SendHttpRequestUseCase.SendResult sr = send.execute(new SendHttpRequestUseCase.SendCommand(
                method.toUpperCase(Locale.ROOT), url, headers, body, followRedirects,
                item.get("timeoutSeconds") instanceof Number n ? n.intValue() : 30,
                maxBytes, false, secretKeys, oauthConnectionId, requestId, extracts, tls, proxy, aws, cookieJarId));

        HttpModels.HttpResponse res = sr.response();
        List<DeclarativeTests.TestResult> testResults = DeclarativeTests.runAll(tests, res,
                text -> JsonPort.safeParse(json, text));
        return new ItemResult(itemId, name, res.status(), res.elapsedMs(), res.error(),
                testResults, sr.extracted(), summaryOf(item));
    }

    @SuppressWarnings("unchecked")
    private static void applyAuth(Map<String, Object> item, Map<String, String> vars, List<HttpModels.Header> headers) {
        if (!(item.get("auth") instanceof Map<?, ?> authObj)) return;
        Map<String, Object> auth = (Map<String, Object>) authObj;
        String type = String.valueOf(auth.getOrDefault("type", "none")).toLowerCase(Locale.ROOT);
        switch (type) {
            case "bearer" -> {
                String token = interpolate(str(auth.get("token")), vars);
                if (token != null && !token.isBlank()) {
                    setHeader(headers, "Authorization", "Bearer " + token);
                }
            }
            case "basic" -> {
                String user = interpolate(str(auth.get("username")), vars);
                String pass = interpolate(str(auth.get("password")), vars);
                String creds = (user == null ? "" : user) + ":" + (pass == null ? "" : pass);
                setHeader(headers, "Authorization", "Basic " + Base64.getEncoder().encodeToString(creds.getBytes(StandardCharsets.UTF_8)));
            }
            case "apikey" -> {
                String in = String.valueOf(auth.getOrDefault("in", "header"));
                if ("query".equalsIgnoreCase(in)) return; // query keys are ignored by the runner
                String key = interpolate(str(auth.get("key")), vars);
                String value = interpolate(str(auth.get("value")), vars);
                if (key != null && !key.isBlank()) {
                    setHeader(headers, key, value == null ? "" : value);
                }
            }
            default -> { }
        }
    }

    private static void setHeader(List<HttpModels.Header> headers, String name, String value) {
        headers.removeIf(h -> h.name() != null && h.name().equalsIgnoreCase(name));
        headers.add(new HttpModels.Header(name, value));
    }

    private static String bodyForSend(Map<String, Object> item, Map<String, String> vars) {
        String mode = str(item.get("bodyMode"));
        if (mode == null) mode = "";
        if ("none".equals(mode)) return "";
        if ("formUrlEncoded".equals(mode) || "multipartForm".equals(mode)) {
            List<Map<String, Object>> params = asMaps(item.get("formParams"));
            StringBuilder sb = new StringBuilder();
            for (Map<String, Object> p : params) {
                Boolean enabled = p.get("enabled") == null ? Boolean.TRUE : asBool(p.get("enabled"));
                if (enabled != null && !enabled) continue;
                String pn = interpolate(str(p.get("name")), vars);
                if (pn == null || pn.isBlank()) continue;
                if (sb.length() > 0) sb.append("&");
                sb.append(pn).append("=").append(encode(interpolate(str(p.get("value")), vars)));
            }
            return sb.toString();
        }
        return interpolate(str(item.get("body")), vars);
    }

    private static String encode(String s) {
        if (s == null) return "";
        return java.net.URLEncoder.encode(s, StandardCharsets.UTF_8);
    }

    static String interpolate(String text, Map<String, String> vars) {
        if (text == null || text.isEmpty()) return text == null ? "" : text;
        Matcher m = VAR_RE.matcher(text);
        StringBuilder sb = new StringBuilder();
        while (m.find()) {
            String name = m.group(1);
            String value = vars.get(name);
            String replacement = value != null ? value : m.group();
            m.appendReplacement(sb, Matcher.quoteReplacement(replacement));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    private static String summaryOf(Map<String, Object> item) {
        String method = str(item.get("method"));
        String url = str(item.get("url"));
        if (url == null || url.isBlank()) return method == null ? "Request" : method;
        return (method == null ? "GET" : method) + " " + url;
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> asMaps(Object o) {
        List<Map<String, Object>> out = new ArrayList<>();
        if (o instanceof List<?> list) {
            for (Object e : list) if (e instanceof Map<?, ?> m) out.add((Map<String, Object>) m);
        }
        return out;
    }

    private static List<?> list(Object o) {
        return o instanceof List<?> l ? l : List.of();
    }

    @SuppressWarnings("unchecked")
    private static Map<String, String> asStrings(Object o) {
        Map<String, String> out = new LinkedHashMap<>();
        if (o instanceof Map<?, ?> m) {
            for (Map.Entry<?, ?> e : m.entrySet()) {
                if (e.getKey() != null && e.getValue() != null) {
                    out.put(String.valueOf(e.getKey()), String.valueOf(e.getValue()));
                }
            }
        }
        return out;
    }

    private static String str(Object o) {
        return o == null ? null : String.valueOf(o);
    }

    private static boolean notBlank(String s) { return s != null && !s.isBlank(); }

    private static Boolean asBool(Object o) {
        if (o instanceof Boolean b) return b;
        if (o instanceof String s) return Boolean.parseBoolean(s);
        return null;
    }
}