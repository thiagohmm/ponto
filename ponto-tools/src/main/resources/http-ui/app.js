(() => {
  const STORE_KEY = "ponto-http-collection-v1";
  const HISTORY_KEY = "ponto-http-history";

  // Per-process token embedded by the server into the page. Required on every
  // /api call — a request without it is a cross-site request and is rejected.
  const TOKEN = window.__PONTO_TOKEN__ || "";

  async function apiFetch(path, opts = {}) {
    const headers = new Headers(opts.headers || {});
    headers.set("X-Ponto-Token", TOKEN);
    const res = await fetch(path, { ...opts, headers });
    if (res.status === 403) {
      const data = await res.json().catch(() => ({}));
      throw new Error(data.error || "Token inválido. Recarregue a página.");
    }
    return res;
  }

  // —— Keychain (Fase 1/2) ——
  // The browser only ever sends the account name; the secret travels to the
  // OS keychain via the server and is never read back into the page.
  async function keychainStatus() {
    try {
      const res = await apiFetch("/api/keychain/status");
      const data = await res.json();
      return !!(data && data.available);
    } catch {
      return false;
    }
  }

  async function keychainSet(account, secret) {
    const res = await apiFetch("/api/keychain/set", {
      method: "PUT",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ account, secret }),
    });
    const data = await res.json().catch(() => ({}));
    if (!res.ok) throw new Error(data.error || "Falha ao gravar no cofre.");
    return true;
  }

  async function keychainDelete(account) {
    const res = await apiFetch("/api/keychain/delete", {
      method: "DELETE",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ account }),
    });
    const data = await res.json().catch(() => ({}));
    if (!res.ok) throw new Error(data.error || "Falha ao apagar do cofre.");
    return true;
  }

  const CONTENT_TYPES = {
    json: "application/json",
    text: "text/plain",
    xml: "application/xml",
    formUrlEncoded: "application/x-www-form-urlencoded",
    multipartForm: "multipart/form-data",
  };

  const $ = (id) => document.getElementById(id);
  const methodEl = $("method");
  const urlEl = $("url");
  const bodyEl = $("body");
  const bodyModeEl = $("body-mode");
  const bodyModeBar = $("body-mode-bar");
  const bodyNone = $("body-none");
  const bodyHighlight = $("body-highlight");
  const bodyWarn = $("body-json-warn");
  const bodyEditorWrap = $("body-editor-wrap");
  const bodyForm = $("body-form");
  const bodyGutter = $("body-gutter");
  const formParamsEl = $("form-params");
  const headersEl = $("headers");
  const reqNameEl = $("req-name");
  const collectionNameEl = $("collection-name");
  const collectionListEl = $("collection-list");
  const filterEl = $("collection-filter");
  const followEl = $("follow");
  const sendBtn = $("btn-send");
  const prettifyBtn = $("btn-prettify");
  const respMeta = $("resp-meta");
  const respBody = $("resp-body");
  const respHeaders = $("resp-headers");
  const respError = $("resp-error");
  const respTruncated = $("resp-truncated");
  const curlDialog = $("curl-dialog");
  const curlText = $("curl-text");
  const curlError = $("curl-error");
  const wslMapEl = $("wsl-map");
  const wslMapWrap = $("wsl-map-wrap");
  const wslBanner = $("wsl-banner");
  const keepScreenEl = $("keep-screen");
  const keepScreenWrap = $("keep-screen-wrap");

  let env = { wsl: false, windowsHost: "" };
  let state = emptyState();
  let suppressSave = false;
  let saveTimer = null;
  let syncTimer = null;
  let syncStatusTimer = null;
  let remoteRevision = 0;
  let bootstrapped = false;

  let lastResponse = null;
  let lastTestResults = null;
  let historyTimer = null;

  function uid() {
    return "r_" + Math.random().toString(36).slice(2, 10) + Date.now().toString(36);
  }

  function folderUid() {
    return "f_" + Math.random().toString(36).slice(2, 10) + Date.now().toString(36);
  }

  // —— Folders ——
  function createFolder(name) {
    const folder = { id: folderUid(), name: (name || "").trim() || "Nova pasta", collapsed: false };
    state.folders.push(folder);
    saveState();
    renderCollection();
    return folder;
  }

  function renameFolder(id, name) {
    const folder = state.folders.find((f) => f.id === id);
    if (!folder) return;
    const trimmed = (name || "").trim();
    folder.name = trimmed || folder.name;
    saveState();
    renderCollection();
  }

  function deleteFolder(id) {
    const idx = state.folders.findIndex((f) => f.id === id);
    if (idx < 0) return;
    state.folders.splice(idx, 1);
    state.items.forEach((it) => {
      if (it.folderId === id) it.folderId = null;
    });
    saveState();
    renderCollection();
  }

  function toggleFolder(id) {
    const folder = state.folders.find((f) => f.id === id);
    if (!folder) return;
    folder.collapsed = !folder.collapsed;
    saveState();
    renderCollection();
  }

  function moveItem(itemId, folderId) {
    const item = state.items.find((i) => i.id === itemId);
    if (!item) return;
    const target = folderId && state.folders.some((f) => f.id === folderId) ? folderId : null;
    if (item.folderId === target) return;
    item.folderId = target;
    saveState();
    renderCollection();
  }

  function folderById(id) {
    return state.folders.find((f) => f.id === id) || null;
  }

  function itemsInFolder(folderId) {
    return state.items.filter((i) => (i.folderId || null) === (folderId || null));
  }

  /**
   * Opens the destination-folder dialog. Resolves with
   * { ok: true, folderId: string|null } on confirm (null = raiz) or
   * { ok: false } on cancel.
   */
  function promptFolder(title = "Onde colocar a requisição?") {
    return new Promise((resolve) => {
      const dialog = $("folder-dialog");
      const titleEl = $("folder-dialog-title");
      const list = $("folder-dialog-list");
      titleEl.textContent = title;
      list.innerHTML = "";
      const rootLabel = document.createElement("label");
      rootLabel.className = "folder-choice";
      const rootInput = document.createElement("input");
      rootInput.type = "radio";
      rootInput.name = "folder-choice";
      rootInput.value = "";
      rootInput.checked = true;
      rootLabel.appendChild(rootInput);
      const rootText = document.createElement("span");
      rootText.textContent = "Sem pasta (raiz)";
      rootLabel.appendChild(rootText);
      list.appendChild(rootLabel);
      state.folders.forEach((f) => {
        const label = document.createElement("label");
        label.className = "folder-choice";
        const input = document.createElement("input");
        input.type = "radio";
        input.name = "folder-choice";
        input.value = f.id;
        label.appendChild(input);
        const text = document.createElement("span");
        text.textContent = "📁 " + f.name;
        label.appendChild(text);
        list.appendChild(label);
      });
      const confirmBtn = $("btn-folder-confirm");
      const cancelBtn = $("btn-folder-cancel");
      const close = (result) => {
        confirmBtn.removeEventListener("click", onConfirm);
        cancelBtn.removeEventListener("click", onCancel);
        dialog.removeEventListener("close", onClose);
        dialog.close();
        resolve(result);
      };
      const onConfirm = () => {
        const checked = list.querySelector('input[name="folder-choice"]:checked');
        close({ ok: true, folderId: checked ? (checked.value || null) : null });
      };
      const onCancel = () => close({ ok: false });
      const onClose = () => close({ ok: false });
      confirmBtn.addEventListener("click", onConfirm);
      cancelBtn.addEventListener("click", onCancel);
      dialog.addEventListener("close", onClose);
      dialog.showModal();
    });
  }

  function inferBodyMode(headers, body) {
    const ct = (headers || [])
      .filter((h) => h.enabled !== false)
      .find((h) => (h.name || "").toLowerCase() === "content-type");
    const v = ((ct && ct.value) || "").toLowerCase();
    if (v.includes("application/json") || v.includes("+json")) return "json";
    if (v.includes("xml")) return "xml";
    if (v.includes("x-www-form-urlencoded")) return "formUrlEncoded";
    if (v.includes("multipart/form-data")) return "multipartForm";
    if (v.includes("text/plain")) return "text";
    if (body && /^\s*[\[{]/.test(body)) return "json";
    if (body && body.trim()) return "text";
    return "none";
  }

  function parseFormBody(body) {
    if (!body) return [{ name: "", value: "", enabled: true }];
    return body.split("&").map((part) => {
      const i = part.indexOf("=");
      const name = i < 0 ? decodeURIComponent(part) : decodeURIComponent(part.slice(0, i));
      const value = i < 0 ? "" : decodeURIComponent(part.slice(i + 1).replace(/\+/g, " "));
      return { name, value, enabled: true };
    });
  }

  function defaultRequest(partial = {}) {
    const headers = partial.headers || [{ name: "Accept", value: "application/json", enabled: true }];
    const body = partial.body || "";
    const bodyMode = partial.bodyMode || inferBodyMode(headers, body);
    const formParams = partial.formParams
      || ((bodyMode === "formUrlEncoded" || bodyMode === "multipartForm")
        ? parseFormBody(body)
        : [{ name: "", value: "", enabled: true }]);
    return {
      id: uid(),
      name: partial.name || "Nova requisição",
      method: partial.method || "GET",
      url: partial.url || "",
      headers,
      body,
      bodyMode,
      formParams,
      folderId: partial.folderId ?? null,
      auth: partial.auth || { type: "none" },
      tests: Array.isArray(partial.tests) ? partial.tests : [],
      vars: partial.vars && typeof partial.vars === "object" ? { ...partial.vars } : {},
    };
  }

  function emptyState() {
    const first = defaultRequest({ name: "Untitled Request" });
    return {
      name: "Minha collection", activeId: first.id, items: [first], folders: [],
      environments: [], activeEnvironmentId: null, collectionVariables: {}, collectionSecretVars: [],
    };
  }

  function normalizeState(raw) {
    if (!raw || !Array.isArray(raw.items) || !raw.items.length) return emptyState();
    raw.folders = Array.isArray(raw.folders) ? raw.folders : [];
    raw.environments = Array.isArray(raw.environments) ? raw.environments : [];
    raw.environments.forEach((e) => {
      if (!e || typeof e !== "object") return;
      if (!e.id) e.id = "env_" + Math.random().toString(36).slice(2, 10);
      if (!e.name || !String(e.name).trim()) e.name = "Environment";
      if (!e.variables || typeof e.variables !== "object") e.variables = {};
      if (!Array.isArray(e.secretVars)) e.secretVars = [];
      e.secretVars = e.secretVars.filter((k) => typeof k === "string" && k.trim());
    });
    const envIds = new Set(raw.environments.map((e) => e.id));
    if (!envIds.has(raw.activeEnvironmentId)) raw.activeEnvironmentId = raw.environments[0] ? raw.environments[0].id : null;
    if (!raw.collectionVariables || typeof raw.collectionVariables !== "object") raw.collectionVariables = {};
    if (!Array.isArray(raw.collectionSecretVars)) raw.collectionSecretVars = [];
    raw.collectionSecretVars = raw.collectionSecretVars.filter((k) => typeof k === "string" && k.trim());
    const folderMap = new Map();
    raw.folders.forEach((f) => {
      if (!f || typeof f !== "object") return;
      if (!f.id) f.id = folderUid();
      if (!f.name || !String(f.name).trim()) f.name = "Pasta";
      if (typeof f.collapsed !== "boolean") f.collapsed = false;
      if (folderMap.has(f.id)) return; // keep first occurrence of duplicate ids
      folderMap.set(f.id, f);
    });
    raw.folders = [...folderMap.values()];
    const folderIds = new Set(folderMap.keys());
    raw.items.forEach((it) => {
      if (!it.id) it.id = uid();
      if (!it.bodyMode) it.bodyMode = inferBodyMode(it.headers, it.body);
      if (!it.formParams) {
        it.formParams = (it.bodyMode === "formUrlEncoded" || it.bodyMode === "multipartForm")
          ? parseFormBody(it.body || "")
          : [{ name: "", value: "", enabled: true }];
      }
      if (!it.folderId || !folderIds.has(it.folderId)) it.folderId = null;
      if (!it.auth || typeof it.auth !== "object") it.auth = { type: "none" };
      if (typeof it.auth.type !== "string") it.auth.type = "none";
      if (!Array.isArray(it.tests)) it.tests = [];
      it.tests.forEach((t) => { if (t && !t.id) t.id = "t_" + Math.random().toString(36).slice(2, 10); });
      if (!Array.isArray(it.extracts)) it.extracts = [];
      if (!it.vars || typeof it.vars !== "object") it.vars = {};
      if (!it.ssl || typeof it.ssl !== "object") it.ssl = null;
      if (!Array.isArray(it.secretVars)) it.secretVars = [];
      it.secretVars = it.secretVars.filter((k) => typeof k === "string" && k.trim());
    });
    const activeId = raw.items.some((i) => i.id === raw.activeId) ? raw.activeId : raw.items[0].id;
    return {
      name: raw.name || "Minha collection",
      activeId,
      items: raw.items,
      folders: raw.folders,
      environments: raw.environments,
      activeEnvironmentId: raw.activeEnvironmentId,
      collectionVariables: raw.collectionVariables,
      collectionSecretVars: raw.collectionSecretVars,
    };
  }

  function localLegacyState() {
    try {
      const raw = JSON.parse(localStorage.getItem(STORE_KEY) || "null");
      if (raw && Array.isArray(raw.items) && raw.items.length) return normalizeState(raw);
    } catch { /* ignore */ }
    try {
      const hist = JSON.parse(localStorage.getItem(HISTORY_KEY) || "[]");
      if (Array.isArray(hist) && hist.length) {
        const items = hist.slice(0, 40).map((h) => defaultRequest({
          name: requestTitle(h.method, h.url),
          method: h.method,
          url: h.url,
          headers: h.headers || [],
          body: h.body || "",
        }));
        return { name: "Minha collection", activeId: items[0].id, items, folders: [] };
      }
    } catch { /* ignore */ }
    return null;
  }

  function saveState() {
    // keep a local mirror for faster paint / offline reopen of the same tab
    try {
      localStorage.setItem(STORE_KEY, JSON.stringify(state));
    } catch { /* ignore quota */ }
    if (!bootstrapped) return;
    clearTimeout(saveTimer);
    saveTimer = setTimeout(pushRemote, 250);
  }

  async function pushRemote() {
    try {
      const res = await apiFetch("/api/collection", {
        method: "PUT",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({
          name: state.name,
          activeId: state.activeId,
          items: state.items,
          folders: state.folders,
          environments: state.environments || [],
          activeEnvironmentId: state.activeEnvironmentId || null,
          collectionVariables: state.collectionVariables || {},
          collectionSecretVars: state.collectionSecretVars || [],
        }),
      });
      const data = await res.json();
      if (res.ok && data.revision != null) remoteRevision = data.revision;
    } catch { /* ignore transient */ }
  }

  async function pullRemote({ force } = {}) {
    try {
      const res = await apiFetch("/api/collection");
      if (!res.ok) return false;
      const data = await res.json();
      const rev = data.revision || 0;
      const items = Array.isArray(data.items) ? data.items : [];
      if (!force && rev && rev === remoteRevision) return true;
      if (!items.length) return false;
      remoteRevision = rev;
      const prevId = state.activeId;
      state = normalizeState(data);
      if (prevId && state.items.some((i) => i.id === prevId)) state.activeId = prevId;
      try { localStorage.setItem(STORE_KEY, JSON.stringify(state)); } catch { /* ignore */ }
      const item = active();
      if (item) fillForm(item);
      renderCollection();
      return true;
    } catch {
      return false;
    }
  }

  async function bootstrapCollection() {
    // Local cache first — the UI paints immediately, with or without the remote server.
    let loaded = await pullRemote({ force: true });
    if (!loaded) {
      const legacy = localLegacyState();
      if (legacy) {
        state = legacy;
      } else {
        state = emptyState();
      }
      bootstrapped = true;
      const item0 = active();
      if (item0) fillForm(item0);
      renderCollection();
    } else {
      bootstrapped = true;
    }
    syncTimer = setInterval(() => {
      if (document.hidden) return;
      pullRemote();
    }, 2000);
    syncStatusTimer = setInterval(() => {
      if (document.hidden) return;
      refreshSyncStatus();
    }, 10000);

    // Remote pull happens after the first paint and may fail: offline is a normal state.
    try {
      const remoteMeta = await apiFetch("/api/remote").then((r) => r.json());
      if (remoteMeta.configured) {
        const res = await apiFetch("/api/remote/pull", { method: "POST" });
        const data = await res.json();
        if (res.ok && Array.isArray(data.items)) {
          remoteRevision = data.revision || 0;
          const prevId = state.activeId;
          state = normalizeState(data);
          if (prevId && state.items.some((i) => i.id === prevId)) state.activeId = prevId;
          bootstrapped = true;
          try { localStorage.setItem(STORE_KEY, JSON.stringify(state)); } catch { /* ignore */ }
          const item = active();
          if (item) fillForm(item);
          renderCollection();
        }
      }
    } catch { /* offline: keeps the local cache */ }
    refreshSyncStatus();
  }

  async function refreshSyncStatus() {
    const el = $("sync-status");
    if (!el) return;
    try {
      const d = await apiFetch("/api/remote").then((r) => r.json());
      if (!d.configured) {
        el.textContent = "Sync desligada — usando o cache local.";
        return;
      }
      if (d.lastSyncOk) {
        el.textContent = d.lastSyncAt
          ? "Sincronizado às " + new Date(d.lastSyncAt).toLocaleTimeString() + "."
          : "Sincronizado.";
        return;
      }
      el.textContent = "Servidor remoto indisponível — usando o cache local"
        + (d.retryInSeconds ? " (nova tentativa em " + d.retryInSeconds + "s)" : "") + ".";
    } catch { /* ignore */ }
  }

  async function loadSyncForm() {
    const data = await apiFetch("/api/remote").then((r) => r.json());
    $("sync-url").value = data.url || "https://ponto-thiagohmm1.us1.pitunnel.net";
    $("sync-user").value = data.user || "";
    $("sync-password").value = "";
    $("sync-password").placeholder = data.hasPassword ? "•••••••• (inalterada)" : "senha";
    $("sync-company").value = data.companyId || 1;
    $("sync-enabled").checked = data.enabled !== false;
    $("sync-status").textContent = data.configured
      ? "Sync configurado — curls no banco do Ponto."
      : "Informe usuário e senha do Ponto para baixar/enviar a collection.";
    $("sync-error").classList.add("hidden");
    refreshSyncStatus();
  }

  async function saveSyncConfig() {
    $("sync-error").classList.add("hidden");
    const body = {
      url: $("sync-url").value.trim(),
      user: $("sync-user").value.trim(),
      password: $("sync-password").value || "********",
      companyId: Number($("sync-company").value) || 1,
      enabled: $("sync-enabled").checked,
    };
    const res = await apiFetch("/api/remote", {
      method: "PUT",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify(body),
    });
    const data = await res.json();
    if (!res.ok) {
      $("sync-error").textContent = data.error || "Falha ao salvar.";
      $("sync-error").classList.remove("hidden");
      return false;
    }
    $("sync-status").textContent = data.configured ? "Salvo. Sync ligado." : "Salvo (sync incompleto).";
    $("sync-password").value = "";
    $("sync-password").placeholder = data.hasPassword ? "•••••••• (inalterada)" : "senha";
    return true;
  }

  async function syncPull() {
    $("sync-error").classList.add("hidden");
    await saveSyncConfig();
    const res = await apiFetch("/api/remote/pull", { method: "POST" });
    const data = await res.json();
    if (!res.ok) {
      $("sync-error").textContent = data.error || "Falha ao baixar.";
      $("sync-error").classList.remove("hidden");
      return;
    }
    remoteRevision = data.revision || 0;
    state = normalizeState(data);
    bootstrapped = true;
    try { localStorage.setItem(STORE_KEY, JSON.stringify(state)); } catch { /* ignore */ }
    const item = active();
    if (item) fillForm(item);
    renderCollection();
    $("sync-status").textContent = "Baixado do servidor (" + (state.items.length) + " requests).";
  }

  async function syncPush() {
    $("sync-error").classList.add("hidden");
    await saveSyncConfig();
    persistFromForm();
    await pushRemote();
    const res = await apiFetch("/api/remote/push", { method: "POST" });
    const data = await res.json();
    if (!res.ok) {
      $("sync-error").textContent = data.error || "Falha ao enviar.";
      $("sync-error").classList.remove("hidden");
      return;
    }
    if (data.revision != null) remoteRevision = data.revision;
    $("sync-status").textContent = "Enviado para o banco do Ponto.";
  }

  function active() {
    return state.items.find((i) => i.id === state.activeId) || null;
  }

  function requestTitle(method, url) {
    try {
      const u = new URL(url);
      const path = u.pathname === "/" ? u.host : u.pathname;
      return path || method || "Request";
    } catch {
      return (url || "").replace(/^https?:\/\//, "").slice(0, 48) || method || "Request";
    }
  }

  function methodClass(method) {
    const m = (method || "GET").toLowerCase();
    if (["get", "post", "put", "delete", "patch", "options", "head"].includes(m)) return "m-" + m;
    return "m-get";
  }

  function ensureMethodOption(method) {
    if (![...methodEl.options].some((o) => o.value === method)) {
      const opt = document.createElement("option");
      opt.value = method;
      opt.textContent = method;
      methodEl.appendChild(opt);
    }
    methodEl.value = method;
    paintMethod();
  }

  function paintMethod() {
    methodEl.className = "method " + methodClass(methodEl.value);
  }

  function addHeaderRow(name = "", value = "", enabled = true) {
    const row = document.createElement("div");
    row.className = "header-row";
    row.innerHTML = `
      <input type="checkbox" class="en" ${enabled ? "checked" : ""} title="Ativo" />
      <input type="text" class="name" placeholder="Key" spellcheck="false" />
      <input type="text" class="value" placeholder="Value" spellcheck="false" />
      <button type="button" class="del" title="Remover" aria-label="Remover">×</button>
    `;
    row.querySelector(".name").value = name;
    row.querySelector(".value").value = value;
    row.querySelector(".del").addEventListener("click", () => {
      row.remove();
      persistFromForm();
    });
    row.querySelector(".en").addEventListener("change", persistFromForm);
    row.querySelector(".name").addEventListener("input", persistFromForm);
    row.querySelector(".value").addEventListener("input", persistFromForm);
    headersEl.appendChild(row);
  }

  function readHeaders() {
    return [...headersEl.querySelectorAll(".header-row")].map((row) => ({
      enabled: row.querySelector(".en").checked,
      name: row.querySelector(".name").value.trim(),
      value: row.querySelector(".value").value,
    }));
  }

  function setHeaders(list) {
    headersEl.innerHTML = "";
    if (!list || !list.length) {
      addHeaderRow();
      return;
    }
    list.forEach((h) => addHeaderRow(h.name || "", h.value || "", h.enabled !== false));
  }

  function setContentType(mode) {
    const headers = readHeaders();
    const idx = headers.findIndex((h) => (h.name || "").toLowerCase() === "content-type");
    if (mode === "none") {
      if (idx >= 0) headers.splice(idx, 1);
    } else {
      const ct = CONTENT_TYPES[mode];
      if (ct) {
        if (idx >= 0) {
          headers[idx].value = ct;
          headers[idx].enabled = true;
        } else {
          headers.push({ name: "Content-Type", value: ct, enabled: true });
        }
      }
    }
    if (!headers.length) headers.push({ name: "", value: "", enabled: true });
    setHeaders(headers);
  }

  function addParamRow(name = "", value = "", enabled = true) {
    const row = document.createElement("div");
    row.className = "header-row";
    row.innerHTML = `
      <input type="checkbox" class="en" ${enabled ? "checked" : ""} title="Ativo" />
      <input type="text" class="name" placeholder="Key" spellcheck="false" />
      <input type="text" class="value" placeholder="Value" spellcheck="false" />
      <button type="button" class="del" title="Remover" aria-label="Remover">×</button>
    `;
    row.querySelector(".name").value = name;
    row.querySelector(".value").value = value;
    row.querySelector(".del").addEventListener("click", () => {
      row.remove();
      persistFromForm();
    });
    row.querySelector(".en").addEventListener("change", persistFromForm);
    row.querySelector(".name").addEventListener("input", persistFromForm);
    row.querySelector(".value").addEventListener("input", persistFromForm);
    formParamsEl.appendChild(row);
  }

  function readFormParams() {
    return [...formParamsEl.querySelectorAll(".header-row")].map((row) => ({
      enabled: row.querySelector(".en").checked,
      name: row.querySelector(".name").value.trim(),
      value: row.querySelector(".value").value,
    }));
  }

  function setFormParams(list) {
    formParamsEl.innerHTML = "";
    if (!list || !list.length) {
      addParamRow();
      return;
    }
    list.forEach((p) => addParamRow(p.name || "", p.value || "", p.enabled !== false));
  }

  function serializeFormParams(params) {
    return (params || [])
      .filter((p) => p.enabled !== false && p.name)
      .map((p) => encodeURIComponent(p.name) + "=" + encodeURIComponent(p.value || ""))
      .join("&");
  }

  function syncGutter() {
    const lines = Math.max(1, (bodyEl.value || "").split("\n").length);
    let out = "";
    for (let i = 1; i <= lines; i++) out += i + (i < lines ? "\n" : "");
    bodyGutter.textContent = out;
  }

  function applyBodyMode(mode, { syncHeader = false } = {}) {
    bodyModeEl.value = mode || "none";
    const isNone = mode === "none";
    const isForm = mode === "formUrlEncoded" || mode === "multipartForm";
    bodyNone.classList.toggle("hidden", !isNone);
    bodyEditorWrap.classList.toggle("hidden", isNone || isForm);
    bodyForm.classList.toggle("hidden", !isForm);
    const mpWrap = $("body-multipart");
    if (mpWrap) mpWrap.classList.toggle("hidden", mode !== "multipartForm");
    prettifyBtn.classList.toggle("hidden", mode !== "json");
    if (mode === "json") bodyEl.placeholder = '{\n  "key": "value"\n}';
    else if (mode === "xml") bodyEl.placeholder = "<root></root>";
    else bodyEl.placeholder = "";
    if (syncHeader) setContentType(mode);
    syncGutter();
    renderBodyHighlight();
    if (mode === "json") scheduleJsonValidation();
    else hideJsonWarn();
  }

  function currentBodyForSend() {
    const mode = bodyModeEl.value;
    if (mode === "none") return "";
    if (mode === "formUrlEncoded" || mode === "multipartForm") {
      return serializeFormParams(readFormParams());
    }
    return bodyEl.value;
  }

  function renderMultipartFiles(item) {
    const list = $("multipart-files");
    if (!list) return;
    list.innerHTML = "";
    const files = (item && item.multipartFiles) || [];
    if (!files.length) {
      const li = document.createElement("li");
      li.className = "muted tiny";
      li.textContent = "Nenhum arquivo — adicione com “+ Arquivo”.";
      list.appendChild(li);
      return;
    }
    files.forEach((f, idx) => {
      const li = document.createElement("li");
      li.className = "mp-item";
      const sizeKb = Math.round((f.base64 || "").length * 3 / 4 / 102.4) / 10;
      const label = document.createElement("span");
      label.className = "mp-label";
      label.textContent = `${f.name || "file"} → ${f.filename || "?"} (${f.contentType || "application/octet-stream"}, ${sizeKb} KB)`;
      const rm = document.createElement("button");
      rm.type = "button";
      rm.className = "btn ghost sm";
      rm.textContent = "×";
      rm.addEventListener("click", () => {
        const it = active();
        if (!it) return;
        it.multipartFiles = (it.multipartFiles || []).filter((_, i) => i !== idx);
        saveState();
        renderMultipartFiles(it);
      });
      li.appendChild(label);
      li.appendChild(rm);
      list.appendChild(li);
    });
  }

  const MAX_UPLOAD_BYTES = 64 * 1024 * 1024;

  function addMultipartFiles(fileList) {
    const item = active();
    if (!item) return;
    if (!item.multipartFiles) item.multipartFiles = [];
    const pending = Array.from(fileList || []);
    let read = 0;
    const next = () => {
      if (read >= pending.length) {
        saveState();
        renderMultipartFiles(item);
        return;
      }
      const file = pending[read++];
      if (file.size > MAX_UPLOAD_BYTES) {
        alert(`“${file.name}” excede o limite de 64 MB.`);
        next();
        return;
      }
      const reader = new FileReader();
      reader.onload = () => {
        const dataUrl = String(reader.result || "");
        const comma = dataUrl.indexOf(",");
        const base64 = comma >= 0 ? dataUrl.slice(comma + 1) : "";
        item.multipartFiles.push({
          name: "file" + (item.multipartFiles.length + 1),
          filename: file.name,
          contentType: file.type || "application/octet-stream",
          base64,
        });
        next();
      };
      reader.onerror = () => next();
      reader.readAsDataURL(file);
    };
    next();
  }

  function renderResponsePreview(data) {
    const pv = $("resp-preview");
    if (!pv) return;
    pv.innerHTML = "";
    pv.classList.add("hidden");
    if (!data) return;
    if (data.savedTo) {
      pv.classList.remove("hidden");
      const p = document.createElement("p");
      p.className = "muted tiny";
      p.textContent = `💾 Resposta salva em disco: ${data.savedTo} (${Math.round((data.bodyBytes || 0) / 102.4) / 10} KB)`;
      pv.appendChild(p);
      return;
    }
    const ct = (data.contentType || "").toLowerCase();
    if (ct.startsWith("image/") && data.body) {
      pv.classList.remove("hidden");
      const img = document.createElement("img");
      img.className = "resp-preview-img";
      img.alt = "preview da resposta";
      img.src = `data:${ct};base64,${data.body}`;
      pv.appendChild(img);
    } else if (ct.includes("pdf") && data.body) {
      pv.classList.remove("hidden");
      const em = document.createElement("embed");
      em.className = "resp-preview-pdf";
      em.type = "application/pdf";
      em.src = `data:application/pdf;base64,${data.body}`;
      pv.appendChild(em);
    }
  }

  function fillForm(item) {
    suppressSave = true;
    ensureMethodOption(item.method || "GET");
    urlEl.value = item.url || "";
    bodyEl.value = item.body || "";
    reqNameEl.value = item.name || "";
    setHeaders(item.headers || []);
    setFormParams(item.formParams || [{ name: "", value: "", enabled: true }]);
    applyBodyMode(item.bodyMode || inferBodyMode(item.headers, item.body));
    fillAuthForm(item);
    renderVarsList(item);
    renderTestsList(item);
    renderExtractsList(item);
    renderSslForm(item);
    renderMultipartFiles(item);
    const saveToEl = $("save-to");
    if (saveToEl) saveToEl.value = (item && item.saveTo) || "";
    updateTestsTabBadge(null);
    syncEnvSelect();
    suppressSave = false;
  }

  function persistFromForm() {
    if (suppressSave) return;
    const item = active();
    if (!item) return;
    item.method = methodEl.value;
    item.url = urlEl.value.trim();
    item.bodyMode = bodyModeEl.value;
    item.formParams = readFormParams();
    item.body = currentBodyForSend();
    // keep raw editor text for non-form modes
    if (item.bodyMode !== "formUrlEncoded" && item.bodyMode !== "multipartForm" && item.bodyMode !== "none") {
      item.body = bodyEl.value;
    }
    item.name = reqNameEl.value.trim() || requestTitle(item.method, item.url);
    item.headers = readHeaders();
    const saveToEl2 = $("save-to");
    item.saveTo = saveToEl2 ? saveToEl2.value.trim() : "";
    saveState();
    renderCollection();
    syncGutter();
  }

  collectionListEl.addEventListener("dragover", (e) => {
    e.preventDefault();
    e.dataTransfer.dropEffect = "move";
  });
  collectionListEl.addEventListener("drop", (e) => {
    e.preventDefault();
    const id = e.dataTransfer.getData("text/plain");
    if (id) moveItem(id, null);
  });

  function selectItem(id) {
    state.activeId = id;
    saveState();
    const item = active();
    if (item && item.folderId) {
      const folder = folderById(item.folderId);
      if (folder && folder.collapsed) {
        folder.collapsed = false;
        saveState();
      }
    }
    if (item) fillForm(item);
    renderCollection();
  }

  function addItem(partial, select = true) {
    const item = defaultRequest(partial);
    if (!partial.name && item.url) item.name = requestTitle(item.method, item.url);
    state.items.unshift(item);
    if (select) state.activeId = item.id;
    saveState();
    if (select) fillForm(item);
    renderCollection();
    return item;
  }

  function removeItem(id, ev) {
    if (ev) ev.stopPropagation();
    state.items = state.items.filter((i) => i.id !== id);
    if (!state.items.length) {
      const blank = defaultRequest({ name: "Untitled Request" });
      state.items = [blank];
      state.activeId = blank.id;
      fillForm(blank);
    } else if (state.activeId === id) {
      state.activeId = state.items[0].id;
      fillForm(state.items[0]);
    }
    saveState();
    renderCollection();
  }

  function matchesFilter(item, q) {
    if (!q) return true;
    return (
      (item.name || "").toLowerCase().includes(q) ||
      (item.url || "").toLowerCase().includes(q) ||
      (item.method || "").toLowerCase().includes(q)
    );
  }

  function renderItem(item) {
    const btn = document.createElement("div");
    btn.className = "col-item" + (item.id === state.activeId ? " active" : "");
    btn.setAttribute("role", "listitem");
    btn.draggable = true;
    btn.innerHTML = `
      <span class="m ${methodClass(item.method)}">${escapeHtml(item.method || "GET")}</span>
      <span class="n">${escapeHtml(item.name || "Untitled")}</span>
      <button type="button" class="del" title="Remover" aria-label="Remover">×</button>
    `;
    btn.addEventListener("click", () => selectItem(item.id));
    btn.querySelector(".del").addEventListener("click", (e) => removeItem(item.id, e));
    btn.addEventListener("dragstart", (e) => {
      e.dataTransfer.setData("text/plain", item.id);
      e.dataTransfer.effectAllowed = "move";
      btn.classList.add("dragging");
    });
    btn.addEventListener("dragend", () => {
      btn.classList.remove("dragging");
      clearDropTargets();
    });
    return btn;
  }

  function clearDropTargets() {
    collectionListEl.querySelectorAll(".drop-target").forEach((el) => el.classList.remove("drop-target"));
  }

  function setupDropTarget(section, folderId) {
    section.addEventListener("dragover", (e) => {
      e.preventDefault();
      e.dataTransfer.dropEffect = "move";
      section.classList.add("drop-target");
    });
    section.addEventListener("dragleave", (e) => {
      if (!section.contains(e.relatedTarget)) section.classList.remove("drop-target");
    });
    section.addEventListener("drop", (e) => {
      e.preventDefault();
      e.stopPropagation();
      section.classList.remove("drop-target");
      const id = e.dataTransfer.getData("text/plain");
      if (id) moveItem(id, folderId);
    });
  }

  function startFolderRename(folder, nameEl) {
    const input = document.createElement("input");
    input.type = "text";
    input.className = "folder-rename";
    input.value = folder.name;
    input.spellcheck = false;
    nameEl.replaceWith(input);
    input.focus();
    input.select();
    let done = false;
    const commit = (save) => {
      if (done) return;
      done = true;
      if (save) renameFolder(folder.id, input.value);
      else renderCollection();
    };
    input.addEventListener("blur", () => commit(true));
    input.addEventListener("keydown", (e) => {
      if (e.key === "Enter") { e.preventDefault(); commit(true); }
      else if (e.key === "Escape") { e.preventDefault(); commit(false); }
    });
  }

  function appendRootSection(rootItems, q) {
    const section = document.createElement("div");
    section.className = "folder-section root-section";
    const head = document.createElement("div");
    head.className = "folder-head root-head";
    head.innerHTML = `<span class="folder-caret"></span><span class="folder-icon">⌂</span><span class="folder-name">Sem pasta</span><span class="folder-count">${rootItems.length}</span>`;
    section.appendChild(head);
    const list = document.createElement("div");
    list.className = "folder-items";
    rootItems.forEach((item) => list.appendChild(renderItem(item)));
    section.appendChild(list);
    setupDropTarget(section, null);
    collectionListEl.appendChild(section);
  }

  function appendFolderSection(folder, items, q) {
    const section = document.createElement("div");
    section.className = "folder-section";
    const head = document.createElement("div");
    head.className = "folder-head";
    const caret = document.createElement("button");
    caret.type = "button";
    caret.className = "folder-caret";
    caret.textContent = folder.collapsed ? "▸" : "▾";
    caret.title = folder.collapsed ? "Expandir" : "Recolher";
    caret.addEventListener("click", (e) => { e.stopPropagation(); toggleFolder(folder.id); });
    const icon = document.createElement("span");
    icon.className = "folder-icon";
    icon.textContent = "📁";
    const name = document.createElement("span");
    name.className = "folder-name";
    name.textContent = folder.name;
    name.title = "Duplo clique para renomear";
    name.addEventListener("dblclick", () => startFolderRename(folder, name));
    const count = document.createElement("span");
    count.className = "folder-count";
    count.textContent = String(items.length);
    const del = document.createElement("button");
    del.type = "button";
    del.className = "folder-del";
    del.title = "Excluir pasta (itens voltam para a raiz)";
    del.setAttribute("aria-label", "Excluir pasta");
    del.textContent = "×";
    del.addEventListener("click", (e) => {
      e.stopPropagation();
      if (confirm(`Excluir a pasta "${folder.name}"? Os itens voltam para a raiz.`)) {
        deleteFolder(folder.id);
      }
    });
    head.appendChild(caret);
    head.appendChild(icon);
    head.appendChild(name);
    head.appendChild(count);
    const run = document.createElement("button");
    run.type = "button";
    run.className = "folder-run";
    run.textContent = "▶";
    run.title = "Executar todos os itens desta pasta";
    run.addEventListener("click", (e) => { e.stopPropagation(); runFolder(folder.id); });
    head.appendChild(run);
    head.appendChild(del);
    section.appendChild(head);
    const list = document.createElement("div");
    list.className = "folder-items" + (folder.collapsed ? " hidden" : "");
    items.forEach((item) => list.appendChild(renderItem(item)));
    section.appendChild(list);
    setupDropTarget(section, folder.id);
    collectionListEl.appendChild(section);
  }

  function renderCollection() {
    const q = (filterEl.value || "").trim().toLowerCase();
    collectionNameEl.textContent = state.name || "Minha collection";
    collectionListEl.innerHTML = "";

    const visibleItems = state.items.filter((i) => matchesFilter(i, q));
    if (!visibleItems.length) {
      collectionListEl.innerHTML = `<p class="col-empty">Nenhuma requisição. Importe um curl ou crie uma nova.</p>`;
      return;
    }

    const hasFolders = state.folders.length > 0;
    const rootItems = visibleItems.filter((i) => !i.folderId);

    if (hasFolders) {
      appendRootSection(rootItems, q);
      state.folders.forEach((folder) => {
        const items = visibleItems.filter((i) => i.folderId === folder.id);
        if (q && !items.length) return; // esconder pastas vazias durante a busca
        appendFolderSection(folder, items, q);
      });
    } else {
      rootItems.forEach((item) => collectionListEl.appendChild(renderItem(item)));
    }
  }

  function switchTab(name) {
    document.querySelectorAll(".request-pane .tab").forEach((t) => {
      t.classList.toggle("on", t.dataset.tab === name);
    });
    $("panel-headers").classList.toggle("hidden", name !== "headers");
    $("panel-body").classList.toggle("hidden", name !== "body");
    const authP = $("panel-auth");
    if (authP) authP.classList.toggle("hidden", name !== "auth");
    const varsP = $("panel-variables");
    if (varsP) varsP.classList.toggle("hidden", name !== "variables");
    const testsP = $("panel-tests");
    if (testsP) testsP.classList.toggle("hidden", name !== "tests");
    const extractsP = $("panel-extracts");
    if (extractsP) extractsP.classList.toggle("hidden", name !== "extracts");
    const sslP = $("panel-ssl");
    if (sslP) sslP.classList.toggle("hidden", name !== "ssl");
    bodyModeBar.classList.toggle("hidden", name !== "body");
  }

  function switchRespTab(name) {
    document.querySelectorAll(".response-pane .tab").forEach((t) => {
      t.classList.toggle("on", t.dataset.rtab === name);
    });
    respBody.classList.toggle("hidden", name !== "body");
    respHeaders.classList.toggle("hidden", name !== "headers");
    const testsList = $("tests-results");
    if (testsList) testsList.classList.toggle("hidden", name !== "tests");
  }

  function updateTestsTabBadge(results) {
    const label = $("tests-badge");
    if (!label) return;
    if (!results || !results.length) { label.textContent = ""; return; }
    const pass = results.filter((r) => r.pass).length;
    const fail = results.filter((r) => !r.pass).length;
    label.textContent = `${pass}✓ ${fail}✗`;
    label.className = "tests-badge " + (fail === 0 ? "ok" : "bad");
  }

  function escapeHtml(s) {
    return String(s)
      .replace(/&/g, "&amp;")
      .replace(/</g, "&lt;")
      .replace(/>/g, "&gt;")
      .replace(/"/g, "&quot;");
  }

  // —— JSON highlight / validation ——
  const JSON_TOKEN = /("(?:\\u[0-9a-fA-F]{4}|\\[^u]|[^\\"])*")(\s*:)?|\b(true|false)\b|\bnull\b|-?(?:0|[1-9]\d*)(?:\.\d+)?(?:[eE][+-]?\d+)?/g;

  /**
   * Remove barra-barra line comments (e barra-estrela block comments) do JSON
   * respeitando literais de string. Conteúdo dentro de strings é mantido.
   */
  function stripJsonComments(text) {
    if (!text) return text;
    let out = "";
    let i = 0;
    let inString = false;
    let escape = false;
    while (i < text.length) {
      const c = text[i];
      if (escape) { out += c; escape = false; i++; continue; }
      if (inString) {
        out += c;
        if (c === "\\") escape = true;
        else if (c === "\"") inString = false;
        i++;
        continue;
      }
      if (c === "\"") { inString = true; out += c; i++; continue; }
      if (c === "/" && text[i + 1] === "/") {
        while (i < text.length && text[i] !== "\n") i++;
        continue;
      }
      if (c === "/" && text[i + 1] === "*") {
        i += 2;
        while (i < text.length && !(text[i] === "*" && text[i + 1] === "/")) i++;
        i += 2;
        continue;
      }
      out += c;
      i++;
    }
    return out;
  }

  function highlightJson(text) {
    if (!text) return "";
    let out = "";
    let last = 0;
    let m;
    JSON_TOKEN.lastIndex = 0;
    while ((m = JSON_TOKEN.exec(text)) !== null) {
      out += escapeHtml(text.slice(last, m.index));
      if (m[1] !== undefined) {
        out += `<span class="tk-str">${escapeHtml(m[1])}</span>`;
        if (m[2] !== undefined) out += `<span class="tk-punc">${escapeHtml(m[2])}</span>`;
      } else if (m[3] !== undefined) {
        out += `<span class="tk-bool">${escapeHtml(m[3])}</span>`;
      } else if (m[0] === "null") {
        out += `<span class="tk-null">${escapeHtml(m[0])}</span>`;
      } else {
        out += `<span class="tk-num">${escapeHtml(m[0])}</span>`;
      }
      last = m.index + m[0].length;
    }
    out += escapeHtml(text.slice(last));
    return out;
  }

  function renderBodyHighlight() {
    if (!bodyHighlight || !bodyEl) return;
    const isJson = bodyModeEl.value === "json";
    bodyHighlight.classList.toggle("hidden", !isJson);
    bodyEl.classList.toggle("json-mode", isJson);
    if (!isJson) return;
    bodyHighlight.innerHTML = highlightJson(bodyEl.value) + "\n";
    syncEditorScroll();
  }

  function syncEditorScroll() {
    if (bodyGutter) bodyGutter.scrollTop = bodyEl.scrollTop;
    if (bodyHighlight) {
      bodyHighlight.scrollTop = bodyEl.scrollTop;
      bodyHighlight.scrollLeft = bodyEl.scrollLeft;
    }
  }

  function showJsonWarn(message) {
    if (!bodyWarn) return;
    bodyWarn.textContent = message;
    bodyWarn.classList.remove("hidden");
  }

  function hideJsonWarn() {
    if (!bodyWarn) return;
    bodyWarn.textContent = "";
    bodyWarn.classList.add("hidden");
  }

  function jsonPositionDetail(text, message) {
    const posMatch = message.match(/position\s+(\d+)/i);
    if (posMatch) {
      const pos = parseInt(posMatch[1], 10);
      const before = text.slice(0, pos);
      const line = before.split("\n").length;
      const col = pos - before.lastIndexOf("\n");
      return ` (linha ${line}, coluna ${col})`;
    }
    const lineMatch = message.match(/line\s+(\d+)\s+column\s+(\d+)/i);
    if (lineMatch) return ` (linha ${lineMatch[1]}, coluna ${lineMatch[2]})`;
    return "";
  }

  let bodyJsonTimer = null;

  function validateBodyJson() {
    if (bodyModeEl.value !== "json") { hideJsonWarn(); return; }
    const text = bodyEl.value || "";
    if (!text.trim()) { hideJsonWarn(); return; }
    try {
      JSON.parse(stripJsonComments(text));
      hideJsonWarn();
    } catch (e) {
      const msg = e && e.message ? e.message : String(e);
      showJsonWarn(`⚠ JSON inválido: ${msg}${jsonPositionDetail(text, msg)}`);
    }
  }

  function scheduleJsonValidation() {
    clearTimeout(bodyJsonTimer);
    bodyJsonTimer = setTimeout(validateBodyJson, 200);
  }

  function renderResponseBody(raw, contentType) {
    const text = raw || "";
    const ct = (contentType || "").toLowerCase();
    const looksJson = ct.includes("json") || /^\s*[\[{]/.test(text);
    if (looksJson) {
      try {
        const pretty = JSON.stringify(JSON.parse(text), null, 2);
        respBody.innerHTML = highlightJson(pretty);
        return;
      } catch { /* fall through to plain text */ }
    }
    respBody.textContent = text;
  }

  function prettify() {
    if (bodyModeEl.value !== "json") return;
    try {
      bodyEl.value = JSON.stringify(JSON.parse(stripJsonComments(bodyEl.value)), null, 2);
      renderBodyHighlight();
      hideJsonWarn();
      persistFromForm();
    } catch (e) {
      showJsonWarn(`⚠ JSON inválido para Prettify: ${e && e.message ? e.message : e}`);
    }
  }

  async function loadEnv() {
    try {
      const res = await apiFetch("/api/env");
      env = await res.json();
      if (env.wsl && env.windowsHost) {
        wslMapWrap.classList.remove("hidden");
        wslBanner.classList.remove("hidden");
        wslBanner.textContent =
          `WSL: localhost → ${env.windowsHost} (opção no rodapé).`;
      }
      if (env.keepScreenOnSupported) {
        await refreshKeepScreenOn();
      }
    } catch { /* ignore */ }
  }

  async function refreshKeepScreenOn() {
    try {
      const res = await apiFetch("/api/keep-screen-on");
      const data = await res.json();
      if (data.supported) {
        keepScreenWrap.classList.remove("hidden");
        keepScreenEl.checked = !!(data.active || data.starting);
        if (data.starting) {
          setTimeout(refreshKeepScreenOn, 1500);
        }
      }
    } catch { /* ignore */ }
  }

  keepScreenEl.addEventListener("change", async () => {
    const desired = keepScreenEl.checked;
    keepScreenEl.disabled = true;
    try {
      const res = await apiFetch("/api/keep-screen-on", {
        method: "PUT",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ enabled: desired }),
      });
      const data = await res.json();
      if (!res.ok) {
        keepScreenEl.checked = !desired;
      } else {
        // Activation is asynchronous: keep the toggle on and poll until it settles.
        keepScreenEl.checked = desired;
        if (desired && data.starting) setTimeout(refreshKeepScreenOn, 1500);
        else if (!desired) keepScreenEl.checked = false;
      }
    } catch {
      keepScreenEl.checked = !desired;
    } finally {
      keepScreenEl.disabled = false;
    }
  });

  // ————————————————————————————————————————————————
  //  BRUNO-STYLE FEATURES: variables/environments, auth, tests,
  //  cURL export, history, import/export.
  // ————————————————————————————————————————————————

  const VAR_RE = /\{\{\s*([A-Za-z0-9_.-]+)\s*\}\}/g;

  function activeEnvironment() {
    if (!Array.isArray(state.environments) || !state.environments.length) return null;
    return state.environments.find((e) => e.id === state.activeEnvironmentId) || null;
  }

  function variableValues(item) {
    // Precedence: request > environment > collection. Secret variables are
    // deliberately absent — their values live in the OS keychain and are
    // resolved server-side at send time (Fase 2).
    const out = new Map();
    const secret = secretVarNames(item);
    const col = state.collectionVariables;
    if (col && typeof col === "object") Object.entries(col).forEach(([k, v]) => { if (k && !secret.has(k)) out.set(k, String(v)); });
    const env = activeEnvironment();
    if (env && env.variables && typeof env.variables === "object") {
      Object.entries(env.variables).forEach(([k, v]) => { if (k && !secret.has(k)) out.set(k, String(v)); });
    }
    const req = item && item.vars;
    if (req && typeof req === "object") {
      Object.entries(req).forEach(([k, v]) => { if (k && !secret.has(k)) out.set(k, String(v)); });
    }
    return out;
  }

  /** Names of secret variables visible to this request (request > env > collection). */
  function secretVarNames(item) {
    const out = new Set();
    const collect = (arr) => { if (Array.isArray(arr)) arr.forEach((k) => { if (k) out.add(k); }); };
    collect(state.collectionSecretVars);
    const env = activeEnvironment();
    if (env) collect(env.secretVars);
    if (item) collect(item.secretVars);
    return out;
  }

  /**
   * Interpolates {{var}} placeholders. Secret variables keep their placeholder
   * (the value is never known in the browser) and are reported in `secrets`.
   * Returns { text, missing: [names], secrets: [names] }.
   */
  function interpolate(text, item) {
    if (text == null) return { text: "", missing: [], secrets: [] };
    const vals = variableValues(item);
    const secrets = secretVarNames(item);
    const missing = new Set();
    const found = new Set();
    const out = String(text).replace(VAR_RE, (m, name) => {
      if (vals.has(name)) return vals.get(name);
      if (secrets.has(name)) { found.add(name); return m; }
      missing.add(name);
      return m;
    });
    return { text: out, missing: [...missing], secrets: [...found] };
  }

  function interpolateAll(item, { url, headers, body }) {
    const u = interpolate(url, item);
    const hs = (headers || []).map((h) => ({
      name: interpolate(h.name, item).text,
      value: interpolate(h.value, item).text,
      enabled: h.enabled !== false,
    }));
    const b = interpolate(body, item);
    const missing = new Set();
    const secrets = new Set();
    for (const t of [u.text, b.text, ...hs.map((h) => h.name), ...hs.map((h) => h.value)]) {
      for (const m of t.matchAll(VAR_RE)) {
        const n = m[1];
        if (secretVarNames(item).has(n)) secrets.add(n);
        else missing.add(n);
      }
    }
    for (const s of u.secrets) secrets.add(s);
    for (const s of b.secrets) secrets.add(s);
    return { url: u.text, headers: hs, body: b.text, missing: [...missing], secrets: [...secrets] };
  }

  // Resolves the full request payload for the current form state,
  // applying interpolation, comments stripping, and auth.
  function resolveRequestForSend(item) {
    const method = (item.method || "GET").toUpperCase();
    let body = currentBodyForSendFor(item);
    let headers = (item.headers || [])
      .filter((h) => h && h.enabled !== false && h.name && String(h.name).trim())
      .map((h) => ({ name: h.name, value: h.value == null ? "" : String(h.value), enabled: true }));
    let url = item.url || "";
    const interpolated = interpolateAll(item, { url, headers, body });
    url = interpolated.url;
    headers = interpolated.headers;
    body = interpolated.body;
    // strip JSON comments after interpolation
    const mode = item.bodyMode || inferBodyMode(headers, body);
    if (mode === "json" && body) {
      try { body = JSON.parse(stripJsonComments(body)); body = JSON.stringify(body); }
      catch { body = stripJsonComments(body); }
    }
    url = applyAuthToUrl(item, url);
    headers = applyAuthToHeaders(item, headers);
    const authHeader = authAuthHeader(item);
    if (authHeader) {
      const existing = headers.find((h) => (h.name || "").toLowerCase() === "authorization");
      if (existing) existing.value = authHeader;
      else headers.push({ name: "Authorization", value: authHeader, enabled: true });
    }
    // Final scan: auth fields can introduce new placeholders (e.g. a bearer
    // token referencing a secret variable). Secret names are reported for the
    // server to resolve — the browser never learns their values.
    const secretSet = new Set(interpolated.secrets || []);
    const missingSet = new Set(interpolated.missing || []);
    const known = secretVarNames(item);
    const finalParts = [url, body, ...headers.map((h) => `${h.name}=${h.value}`)];
    for (const part of finalParts) {
      if (part == null) continue;
      for (const m of String(part).matchAll(VAR_RE)) {
        const n = m[1];
        if (known.has(n)) secretSet.add(n);
        else missingSet.add(n);
      }
    }
    return { method, url, headers, body, missing: [...missingSet], secrets: [...secretSet] };
  }

  function currentBodyForSendFor(item) {
    if (item.bodyMode === "formUrlEncoded" || item.bodyMode === "multipartForm") {
      return serializeFormParams(item.formParams || []);
    }
    if (item.bodyMode === "none") return "";
    return item.body || "";
  }

  // —— OAuth2 (Fase 3) ——
  function oauthConnectionId() {
    const item = active();
    // connection id must be [A-Za-z0-9_-]{1,128}; item ids (r_…) qualify.
    return item ? "req_" + String(item.id).replace(/[^A-Za-z0-9_-]/g, "_").slice(0, 120) : null;
  }

  async function updateOAuthStatus() {
    const line = $("oauth-status-line");
    const jwtDetails = $("oauth-jwt-details");
    const jwtPre = $("oauth-jwt-pre");
    const item = active();
    if (!line || !item || item.auth?.type !== "oauth2") {
      if (line) line.textContent = "";
      if (jwtDetails) jwtDetails.classList.add("hidden");
      return;
    }
    const connId = oauthConnectionId();
    try {
      const res = await apiFetch(`/api/oauth/status?connectionId=${encodeURIComponent(connId)}`);
      const data = await res.json();
      if (!data.connected) {
        line.textContent = "Desconectado. Clique em Conectar para autorizar.";
        if (jwtDetails) jwtDetails.classList.add("hidden");
        return;
      }
      line.textContent = data.jwtUsable
        ? "Conectado · JWT válido."
        : "Conectado · JWT expirado — será renovado automaticamente ao enviar.";
      line.classList.add("ok");
      if (data.jwtHeader && Object.keys(data.jwtHeader).length && data.jwt && Object.keys(data.jwt).length && jwtPre && jwtDetails) {
        jwtDetails.classList.remove("hidden");
        jwtPre.textContent =
          "Header:\n" + JSON.stringify(data.jwtHeader, null, 2) + "\n\nPayload:\n" + JSON.stringify(data.jwt, null, 2);
      } else if (jwtDetails) {
        jwtDetails.classList.add("hidden");
      }
    } catch (e) {
      line.textContent = "Falha ao consultar status: " + (e.message || e);
      if (jwtDetails) jwtDetails.classList.add("hidden");
    }
  }

  async function connectOAuth() {
    const item = active();
    if (!item || item.auth?.type !== "oauth2") return;
    const grant = $("oauth-grant")?.value || "authorization_code";
    if (grant === "client_credentials") {
      const tokenUrl = $("auth-oauth-token-url")?.value.trim();
      const clientId = $("auth-oauth-client-id")?.value.trim();
      const clientSecret = $("auth-oauth-client-secret")?.value || "";
      const scopes = $("auth-oauth-scope")?.value.trim() || "";
      if (!clientId || !tokenUrl) {
        const line = $("oauth-status-line");
        if (line) line.textContent = "Preencha Client ID e Token URL.";
        return;
      }
      const connId = oauthConnectionId();
      try {
        const res = await apiFetch("/api/oauth/cc", {
          method: "POST",
          headers: { "Content-Type": "application/json" },
          body: JSON.stringify({ connectionId: connId, tokenUrl, clientId, clientSecret, scopes }),
        });
        const data = await res.json();
        if (!res.ok) throw new Error(data.error || "Falha no client_credentials.");
        const line = $("oauth-status-line");
        if (line) line.textContent = "Token client_credentials obtido e guardado no cofre.";
        updateOAuthStatus();
      } catch (e) {
        const line = $("oauth-status-line");
        if (line) line.textContent = "Erro: " + (e.message || e);
      }
      return;
    }
    const clientId = $("auth-oauth-client-id")?.value.trim();
    const authUrl = $("auth-oauth-auth-url")?.value.trim();
    const tokenUrl = $("auth-oauth-token-url")?.value.trim();
    const clientSecret = $("auth-oauth-client-secret")?.value || "";
    const scopes = $("auth-oauth-scope")?.value.trim() || "";
    if (!clientId || !authUrl || !tokenUrl) {
      const line = $("oauth-status-line");
      if (line) line.textContent = "Preencha Client ID, Authorization URL e Token URL.";
      return;
    }
    const connId = oauthConnectionId();
    const redirectUri = location.origin + "/oauth/callback";
    try {
      const res = await apiFetch("/api/oauth/start", {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({
          connectionId: connId,
          authUrl, tokenUrl, clientId, clientSecret, scopes, redirectUri,
        }),
      });
      const data = await res.json();
      if (!res.ok) throw new Error(data.error || "Falha ao iniciar OAuth2.");
      const line = $("oauth-status-line");
      if (line) line.textContent = "Abrindo o provider… autorize e volte aqui.";
      window.open(data.authorizeUrl, "_blank", "noopener,noreferrer");
      // poll status until connected (callback may take a few seconds)
      setTimeout(updateOAuthStatus, 3000);
    } catch (e) {
      const line = $("oauth-status-line");
      if (line) line.textContent = "Erro: " + (e.message || e);
    }
  }

  async function discoverOAuth() {
    const item = active();
    if (!item || item.auth?.type !== "oauth2") return;
    const issuer = $("oauth-issuer")?.value.trim();
    const line = $("oauth-status-line");
    if (!issuer) { if (line) line.textContent = "Informe o issuer para discovery."; return; }
    try {
      const res = await apiFetch("/api/oauth/discover", {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ issuer }),
      });
      const data = await res.json();
      if (!res.ok) throw new Error(data.error || "Falha no discovery.");
      const authUrl = data.authorization_endpoint || "";
      const tokenUrl = data.token_endpoint || "";
      if (authUrl) { const el = $("auth-oauth-auth-url"); if (el) el.value = authUrl; }
      if (tokenUrl) { const el = $("auth-oauth-token-url"); if (el) el.value = tokenUrl; }
      if (line) line.textContent = (authUrl || tokenUrl) ? "URLs preenchidas pelo discovery." : "Discovery não trouxe authorization/token endpoint.";
    } catch (e) {
      if (line) line.textContent = "Erro: " + (e.message || e);
    }
  }

  async function disconnectOAuth() {
    const item = active();
    if (!item || item.auth?.type !== "oauth2") return;
    const connId = oauthConnectionId();
    try {
      await apiFetch("/api/oauth/disconnect", {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ connectionId: connId }),
      });
    } catch { /* already gone */ }
    updateOAuthStatus();
  }

  // —— Auth ——
  function authAuthHeader(item) {
    const a = item && item.auth;
    if (!a || !a.type || a.type === "none") return null;
    if (a.type === "basic") {
      const creds = `${interpolate(a.username || "", item).text}:${interpolate(a.password || "", item).text}`;
      return "Basic " + btoa(unescape(encodeURIComponent(creds)));
    }
    if (a.type === "bearer") {
      const t = interpolate(a.token || "", item).text;
      return t ? "Bearer " + t : null;
    }
    return null;
  }

  function applyAuthToUrl(item, url) {
    const a = item && item.auth;
    if (!a || !a.type) return url;
    if (a.type === "apiKey" && a.addTo === "query") {
      const key = interpolate(a.key || "", item).text;
      const value = interpolate(a.value || "", item).text;
      if (!key) return url;
      const sep = url.includes("?") ? "&" : "?";
      return `${url}${sep}${encodeURIComponent(key)}=${encodeURIComponent(value)}`;
    }
    return url;
  }

  function applyAuthToHeaders(item, headers) {
    const a = item && item.auth;
    if (!a || !a.type) return headers;
    const out = [...headers];
    if (a.type === "apiKey" && a.addTo !== "query") {
      const key = interpolate(a.key || "", item).text;
      const value = interpolate(a.value || "", item).text;
      if (key) out.push({ name: key, value, enabled: true });
    }
    const authHeader = authAuthHeader(item);
    if (authHeader) {
      const existing = out.find((h) => (h.name || "").toLowerCase() === "authorization" && h.enabled !== false);
      if (!existing) out.push({ name: "Authorization", value: authHeader, enabled: true });
    }
    return out;
  }

  // —— Tests (run in the browser over the response) ——
  function getJsonPath(obj, path) {
    if (!path || path === "$" || path === "") return obj;
    let cur = obj;
    for (const part of String(path).split(".")) {
      if (cur == null) return undefined;
      cur = cur[part];
    }
    return cur;
  }

  function testOpsFor(target) {
    if (target === "status") return ["equals", "gte", "lt", "in"];
    if (target === "body") return ["contains", "equals", "matches", "exists"];
    if (target === "header") return ["exists", "equals", "contains"];
    if (target === "json") return ["exists", "equals", "contains"];
    return [];
  }

  function runOneTest(test, data) {
    if (!test || test.enabled === false) return { enabled: false, pass: null, detail: "desativado" };
    const target = test.target;
    const op = test.op;
    const expected = test.expected == null ? "" : String(test.expected);
    try {
      if (target === "status") {
        const code = Number(data.status);
        if (op === "equals") return { enabled: true, pass: code === Number(expected), detail: `status ${code} ${code === Number(expected) ? "==" : "!="} ${expected}` };
        if (op === "gte") return { enabled: true, pass: code >= Number(expected), detail: `status ${code} >= ${expected}` };
        if (op === "lt") return { enabled: true, pass: code < Number(expected), detail: `status ${code} < ${expected}` };
        if (op === "in") {
          const set = expected.split(",").map((s) => Number(s.trim())).filter((n) => !Number.isNaN(n));
          return { enabled: true, pass: set.includes(code), detail: `status ${code} ${set.includes(code) ? "∈" : "∉"} [${set.join(", ")}]` };
        }
      } else if (target === "body") {
        const body = typeof data.body === "string" ? data.body : "";
        if (op === "exists") return { enabled: true, pass: body.length > 0, detail: `corpo com ${body.length} bytes` };
        if (op === "contains") return { enabled: true, pass: body.includes(expected), detail: `corpo ${body.includes(expected) ? "contém" : "não contém"} "${expected.slice(0, 60)}"` };
        if (op === "equals") return { enabled: true, pass: body === expected, detail: "corpo == esperado" };
        if (op === "matches") {
          const re = new RegExp(expected);
          return { enabled: true, pass: re.test(body), detail: `corpo ${re.test(body) ? "casa" : "não casa"} /${expected.slice(0, 60)}/` };
        }
      } else if (target === "header") {
        const name = (test.header || "").toLowerCase();
        const found = (data.headers || []).find((h) => (h.name || "").toLowerCase() === name);
        if (op === "exists") return { enabled: true, pass: !!found, detail: found ? `header "${test.header}" encontrado` : `header "${test.header}" ausente` };
        if (op === "equals") return { enabled: true, pass: !!found && found.value === expected, detail: `"${test.header}" = "${found ? found.value : "(ausente)"}"` };
        if (op === "contains") return { enabled: true, pass: !!found && String(found.value || "").includes(expected), detail: `"${test.header}" ${found && String(found.value || "").includes(expected) ? "contém" : "não contém"} "${expected}"` };
      } else if (target === "json") {
        let json;
        try { json = JSON.parse(typeof data.body === "string" ? data.body : ""); } catch { return { enabled: true, pass: false, detail: "corpo não é JSON válido" }; }
        const value = getJsonPath(json, test.path || "$");
        if (op === "exists") return { enabled: true, pass: value !== undefined, detail: `path ${test.path || "$"} ${value !== undefined ? "existe" : "não existe"}` };
        if (op === "equals") {
          const eq = JSON.stringify(value) === expected || String(value) === expected;
          return { enabled: true, pass: eq, detail: `${test.path} == ${JSON.stringify(expected)} (${JSON.stringify(value)})` };
        }
        if (op === "contains") {
          const s = typeof value === "string" ? value : JSON.stringify(value);
          return { enabled: true, pass: s.includes(expected), detail: `${test.path} ${s.includes(expected) ? "contém" : "não contém"} "${expected.slice(0, 60)}"` };
        }
      }
    } catch (e) {
      return { enabled: true, pass: false, detail: `erro: ${e.message || e}` };
    }
    return { enabled: true, pass: false, detail: "operação desconhecida" };
  }

  function runTests(item, data) {
    const tests = Array.isArray(item && item.tests) ? item.tests : [];
    return tests.filter((t) => t && t.enabled !== false).map((t) => ({ ...t, ...runOneTest(t, data) }));
  }

  function testLabel(t) {
    if (t.target === "status") return `Status ${t.op} ${t.expected}`;
    if (t.target === "body") return `Body ${t.op} ${t.expected || ""}`;
    if (t.target === "header") return `Header ${t.header || "?"} ${t.op} ${t.expected || ""}`;
    if (t.target === "json") return `JSON ${t.path || "$"} ${t.op} ${t.expected || ""}`;
    return "Teste";
  }

  function showTestsTab(results, error) {
    if (!results && !error) return;
    updateTestsTabBadge(results);
    const list = $("tests-results");
    if (!list) return;
    list.innerHTML = "";
    if (error) {
      const li = document.createElement("li");
      li.className = "test-row error";
      li.textContent = error;
      list.appendChild(li);
      return;
    }
    const visible = (results || []).filter((r) => r.enabled !== false);
    if (!visible.length) {
      const li = document.createElement("li");
      li.className = "test-row muted";
      li.textContent = "Nenhum teste configurado para esta requisição.";
      list.appendChild(li);
      return;
    }
    visible.forEach((r) => {
      const li = document.createElement("li");
      li.className = "test-row " + (r.pass ? "pass" : "fail");
      const icon = document.createElement("span");
      icon.className = "test-icon";
      icon.textContent = r.pass ? "✓" : "✗";
      const text = document.createElement("span");
      text.className = "test-text";
      text.innerHTML = `<strong>${escapeHtml(testLabel(r))}</strong><span class="muted">${escapeHtml(r.detail || "")}</span>`;
      li.appendChild(icon);
      li.appendChild(text);
      list.appendChild(li);
    });
  }

  // —— cURL export ——
  function buildCurl(item, opts = {}) {
    const resolved = resolveRequestForSend(item);
    const method = opts.method || resolved.method;
    const url = opts.url || resolved.url;
    const body = opts.body !== undefined ? opts.body : resolved.body;
    const headers = opts.headers || resolved.headers;
    const esc = (s) => `'${String(s).replace(/'/g, `'\\''`)}'`;
    const parts = ["curl", "-X", method];
    if (headers && headers.length) {
      headers.forEach((h) => {
        if (h.enabled === false || !h.name) return;
        parts.push("-H", esc(`${h.name}: ${h.value}`));
      });
    }
    if (body != null && body !== "") {
      parts.push("-d", esc(body));
    }
    parts.push(esc(url));
    return parts.join(" \\\n  ");
  }

  function openCurlExport() {
    const item = active();
    if (!item) return;
    try {
      $("curl-export-text").value = buildCurl(item);
      $("curl-export-dialog").showModal();
    } catch (e) {
      $("curl-export-text").value = "Não foi possível gerar o cURL.";
      $("curl-export-dialog").showModal();
    }
  }

  // —— History (browser-local) ——
  const HISTORY_KEY_UI = "ponto-http-history-v1";

  function loadHistory() {
    try { return JSON.parse(localStorage.getItem(HISTORY_KEY_UI) || "[]"); } catch { return []; }
  }

  function recordHistory(item, data) {
    try {
      const hist = loadHistory();
      const bodyText = data && typeof data.body === "string" ? data.body : "";
      const preview = bodyText.length > 2000 ? bodyText.slice(0, 2000) + "\n…" : bodyText;
      hist.unshift({
        id: "h_" + Math.random().toString(36).slice(2, 10),
        name: item.name || requestTitle(item.method, item.url),
        method: item.method,
        url: item.url,
        status: data.status,
        elapsedMs: data.elapsedMs,
        time: Date.now(),
        contentType: data.contentType || "",
        bodyBytes: data.bodyBytes || 0,
        preview,
        error: data.error || null,
        snapshot: {
          method: item.method, url: item.url, headers: item.headers,
          body: item.body, bodyMode: item.bodyMode, formParams: item.formParams,
          auth: item.auth ? { ...item.auth } : undefined,
          vars: item.vars ? { ...item.vars } : undefined,
        },
      });
      if (hist.length > 100) hist.length = 100;
      localStorage.setItem(HISTORY_KEY_UI, JSON.stringify(hist));
    } catch { /* quota */ }
  }

  function formatBytes(n) {
    if (n == null) return "";
    if (n < 1024) return n + " B";
    if (n < 1024 * 1024) return (n / 1024).toFixed(1) + " kB";
    return (n / (1024 * 1024)).toFixed(1) + " MB";
  }

  function openHistoryDialog() {
    const list = $("history-list");
    const hist = loadHistory();
    list.innerHTML = "";
    if (!hist.length) {
      const li = document.createElement("li");
      li.className = "history-empty";
      li.textContent = "Nenhum histórico ainda. Envie uma requisição para preencher.";
      list.appendChild(li);
    } else {
      hist.forEach((h) => {
        const li = document.createElement("li");
        li.className = "history-row";
        const head = document.createElement("div");
        head.className = "history-head";
        const m = document.createElement("span");
        m.className = "method " + methodClass(h.method);
        m.textContent = h.method;
        const url = document.createElement("span");
        url.className = "history-url";
        url.textContent = h.url || "(sem url)";
        url.title = h.url || "";
        const meta = document.createElement("span");
        meta.className = "muted history-meta";
        const d = new Date(h.time);
        const size = h.bodyBytes ? formatBytes(h.bodyBytes) : "";
        meta.textContent = `${d.toLocaleTimeString("pt-BR", { hour: "2-digit", minute: "2-digit" })} · ${h.status || "?"} · ${h.elapsedMs || 0} ms${size ? " · " + size : ""}`;
        head.appendChild(m);
        head.appendChild(url);
        head.appendChild(meta);

        const actions = document.createElement("div");
        actions.className = "history-actions";
        const previewBtn = document.createElement("button");
        previewBtn.type = "button";
        previewBtn.className = "btn ghost sm";
        previewBtn.textContent = "Preview";
        previewBtn.addEventListener("click", () => togglePreview(li, h));
        const resendBtn = document.createElement("button");
        resendBtn.type = "button";
        resendBtn.className = "btn primary sm";
        resendBtn.textContent = "Reenviar";
        resendBtn.addEventListener("click", () => {
          if (h.snapshot) {
            const item = addItem({ name: h.name, ...h.snapshot, folderId: null });
            $("history-dialog").close();
            if (item) setTimeout(() => send(), 50);
          } else {
            $("history-dialog").close();
          }
        });
        const restore = document.createElement("button");
        restore.type = "button";
        restore.className = "btn ghost sm";
        restore.textContent = "Restaurar";
        restore.addEventListener("click", () => {
          if (h.snapshot) addItem({ name: h.name, ...h.snapshot, folderId: null });
          $("history-dialog").close();
        });
        actions.appendChild(previewBtn);
        actions.appendChild(resendBtn);
        actions.appendChild(restore);
        head.appendChild(actions);

        li.appendChild(head);

        if (h.preview || h.error) {
          const pre = document.createElement("pre");
          pre.className = "history-preview hidden";
          pre.textContent = h.error || (h.preview || "(resposta vazia)");
          li.appendChild(pre);
        }
        list.appendChild(li);
      });
    }
    $("history-dialog").showModal();
  }

  function togglePreview(li, h) {
    const pre = li.querySelector(".history-preview");
    if (pre) {
      pre.classList.toggle("hidden");
    }
  }

  // —— Import / Export (native JSON + Postman v2.1) ——
  function downloadText(filename, text, mime) {
    const blob = new Blob([text], { type: mime || "application/json" });
    const url = URL.createObjectURL(blob);
    const a = document.createElement("a");
    a.href = url;
    a.download = filename;
    document.body.appendChild(a);
    a.click();
    a.remove();
    setTimeout(() => URL.revokeObjectURL(url), 1000);
  }

  function nativeExportPayload() {
    return {
      format: "ponto-http-collection",
      version: 1,
      name: state.name,
      activeId: state.activeId,
      items: state.items,
      folders: state.folders,
      environments: state.environments || [],
      activeEnvironmentId: state.activeEnvironmentId || null,
      collectionVariables: state.collectionVariables || {},
      collectionSecretVars: state.collectionSecretVars || [],
    };
  }

  function postmanExport() {
    const collection = {
      info: {
        name: state.name || "Minha collection",
        schema: "https://schema.getpostman.com/json/collection/v2.1.0/collection.json",
      },
      item: [],
    };
    if (state.collectionVariables && Object.keys(state.collectionVariables).length) {
      collection.variable = Object.entries(state.collectionVariables)
        .filter(([k]) => k)
        .map(([key, value]) => ({ key, value: String(value) }));
    }
    if (state.collectionSecretVars && state.collectionSecretVars.length) {
      collection.variable = [...(collection.variable || []), ...state.collectionSecretVars
        .filter((k) => k)
        .map((key) => ({ key, type: "secret" }))];
    }
    // Folders become nested items; root items at top level.
    const items = state.items || [];
    const folders = state.folders || [];
    for (const folder of folders) {
      const folderItems = items.filter((i) => (i.folderId || null) === folder.id).map(postmanRequest);
      collection.item.push({ name: folder.name, item: folderItems });
    }
    const rootItems = items.filter((i) => !i.folderId || !folders.some((f) => f.id === i.folderId)).map(postmanRequest);
    collection.item.push(...rootItems);
    return collection;
  }

  function postmanRequest(item) {
    const header = (item.headers || [])
      .filter((h) => h && h.name && h.name.trim() && h.enabled !== false)
      .map((h) => ({ key: h.name, value: h.value == null ? "" : String(h.value) }));
    const request = {
      method: item.method || "GET",
      header,
      url: { raw: item.url || "" },
    };
    const mode = item.bodyMode || "none";
    if (mode !== "none" && item.body) {
      if (mode === "formUrlEncoded") {
        request.body = {
          mode: "urlencoded",
          urlencoded: (item.formParams || [])
            .filter((p) => p && p.enabled !== false && p.name)
            .map((p) => ({ key: p.name, value: p.value == null ? "" : String(p.value) })),
        };
      } else if (mode === "multipartForm") {
        request.body = {
          mode: "formdata",
          formdata: (item.formParams || [])
            .filter((p) => p && p.enabled !== false && p.name)
            .map((p) => ({ key: p.name, value: p.value == null ? "" : String(p.value), type: "text" })),
        };
      } else {
        request.body = { mode: "raw", raw: item.body };
        request.body.options = { raw: { language: mode === "json" ? "json" : "text" } };
      }
    }
    return { name: item.name || requestTitle(item.method, item.url), request };
  }

  function exportCollection(format) {
    if (format === "postman") {
      const json = postmanExport();
      downloadText(`${(state.name || "collection").replace(/[^\w.-]+/g, "_")}.postman_collection.json`, JSON.stringify(json, null, 2));
    } else {
      downloadText(`${(state.name || "collection").replace(/[^\w.-]+/g, "_")}.json`, JSON.stringify(nativeExportPayload(), null, 2));
    }
  }

  function detectFormat(text) {
    try {
      const parsed = JSON.parse(text);
      if (parsed && parsed.info && parsed.info.schema && String(parsed.info.schema).includes("getpostman")) return { format: "postman", data: parsed };
      if (parsed && parsed.info && parsed.info.schema && String(parsed.info.schema).includes("postman")) return { format: "postman", data: parsed };
      if (parsed && parsed.format === "ponto-http-collection") return { format: "ponto", data: parsed };
      if (parsed && Array.isArray(parsed.items) && parsed.items.length) return { format: "ponto", data: parsed };
      return { format: null, data: parsed };
    } catch {
      return { format: null, data: null };
    }
  }

  function postmanToState(collection) {
    const env = {
      name: collection.info && collection.info.name ? collection.info.name : "Collection importada",
      activeId: null,
      items: [],
      folders: [],
      environments: [],
      activeEnvironmentId: null,
      collectionVariables: {},
    };
    if (Array.isArray(collection.variable)) {
      collection.variable.forEach((v) => {
        if (!v || !v.key) return;
        if (v.type === "secret") {
          // Postman stores secret variables by reference only — the value lives
          // in the keychain. Keep just the key.
          env.collectionSecretVars = env.collectionSecretVars || [];
          env.collectionSecretVars.push(String(v.key));
        } else {
          env.collectionVariables[v.key] = String(v.value == null ? "" : v.value);
        }
      });
    }
    const folderNames = new Map(); // postmanFolderId-ish → nostro id
    const processItems = (items, folderId) => {
      if (!Array.isArray(items)) return;
      for (const it of items) {
        if (!it) continue;
        if (Array.isArray(it.item)) {
          // folder
          const folderName = String(it.name || "Pasta");
          let folder = env.folders.find((f) => f.name === folderName);
          if (!folder) {
            folder = { id: folderUid(), name: folderName, collapsed: false };
            env.folders.push(folder);
          }
          folderNames.set(`${folderName}`, folder.id);
          processItems(it.item, folder.id);
          continue;
        }
        const req = it.request || it;
        const method = String(req.method || "GET").toUpperCase();
        const url = typeof req.url === "string" ? req.url : (req.url && (req.url.raw || req.url.original)) || "";
        const headers = Array.isArray(req.header) ? req.header.map((h) => ({
          name: String(h && h.key != null ? h.key : ""),
          value: h && h.value != null ? String(h.value) : "",
          enabled: !(h && (h.disabled === true)),
        })) : [];
        let body = "";
        let bodyMode = "none";
        let formParams = [{ name: "", value: "", enabled: true }];
        if (req.body) {
          if (req.body.mode === "raw" && req.body.raw) {
            const lang = req.body.options && req.body.options.raw && req.body.options.raw.language;
            body = String(req.body.raw);
            bodyMode = lang === "json" || /^\s*[\[{]/.test(body) ? "json" : "text";
          } else if (req.body.mode === "urlencoded" && Array.isArray(req.body.urlencoded)) {
            bodyMode = "formUrlEncoded";
            formParams = req.body.urlencoded
              .filter((p) => p && p.key)
              .map((p) => ({ name: String(p.key), value: p.value == null ? "" : String(p.value), enabled: true }));
            body = serializeFormParams(formParams);
          } else if (req.body.mode === "formdata" && Array.isArray(req.body.formdata)) {
            bodyMode = "multipartForm";
            formParams = req.body.formdata
              .filter((p) => p && p.key)
              .map((p) => ({ name: String(p.key), value: p.value == null ? "" : String(p.value), enabled: true }));
            body = serializeFormParams(formParams);
          }
        }
        if (!headers.length) headers.push({ name: "Accept", value: "application/json", enabled: true });
        const item = defaultRequest({
          name: it.name || requestTitle(method, url),
          method,
          url,
          headers,
          body,
          bodyMode,
          formParams,
          folderId: folderId || null,
        });
        item.folderId = folderId || null;
        env.items.push(item);
      }
    };
    processItems(collection.item, null);
    env.activeId = env.items.length ? env.items[0].id : null;
    return env;
  }

  function nativeToState(data) {
    const next = {
      name: data.name || "Minha collection",
      activeId: data.activeId || null,
      items: Array.isArray(data.items) ? data.items : [],
      folders: Array.isArray(data.folders) ? data.folders : [],
      environments: Array.isArray(data.environments) ? data.environments : [],
      activeEnvironmentId: data.activeEnvironmentId || null,
      collectionVariables: data.collectionVariables && typeof data.collectionVariables === "object" ? data.collectionVariables : {},
      collectionSecretVars: Array.isArray(data.collectionSecretVars) ? data.collectionSecretVars.filter((k) => typeof k === "string" && k.trim()) : [],
    };
    if (!next.activeId || !next.items.some((i) => i.id === next.activeId)) next.activeId = next.items[0] ? next.items[0].id : null;
    if (!next.environments.some((e) => e.id === next.activeEnvironmentId)) {
      next.activeEnvironmentId = next.environments[0] ? next.environments[0].id : null;
    }
    return normalizeState(next);
  }

  function applyImportedState(next) {
    state = normalizeState(next);
    bootstrapped = true;
    try { localStorage.setItem(STORE_KEY, JSON.stringify(state)); } catch { /* ignore */ }
    const item = active();
    if (item) fillForm(item);
    renderCollection();
    pushRemote();
  }

  function importCollectionFromFile(file) {
    if (!file) return;
    const reader = new FileReader();
    reader.onload = () => {
      const text = String(reader.result || "");
      const { format, data } = detectFormat(text);
      if (format === "postman") {
        if (!confirm(`Importar collection Postman "${(data.info && data.info.name) || "?"}" e substituir a collection atual?`)) return;
        const next = postmanToState(data);
        if (!next.items.length) {
          alert("Nenhum request encontrado no arquivo Postman.");
          return;
        }
        applyImportedState(next);
      } else if (format === "ponto") {
        if (!confirm(`Importar collection "${data.name || "?"}" e substituir a collection atual?`)) return;
        applyImportedState(nativeToState(data));
      } else {
        alert("Formato não reconhecido. Envie um arquivo .json (ponto-http) ou .postman_collection.json.");
      }
    };
    reader.onerror = () => alert("Falha ao ler o arquivo.");
    reader.readAsText(file);
  }

  // —— Environments UI helpers ——
  function currentEnvSelectValue() {
    return activeEnvironment() ? activeEnvironment().id : "";
  }

  function syncEnvSelect() {
    const sel = $("env-select");
    if (!sel) return;
    sel.innerHTML = "";
    const none = document.createElement("option");
    none.value = "";
    none.textContent = "Sem environment";
    sel.appendChild(none);
    (state.environments || []).forEach((e) => {
      const opt = document.createElement("option");
      opt.value = e.id;
      opt.textContent = e.name || "Environment";
      sel.appendChild(opt);
    });
    sel.value = currentEnvSelectValue();
  }

  // ————————————————————————————————————————————————
  //  Auth / Variables / Tests / Environments UI
  // ————————————————————————————————————————————————

  function currentAuth() {
    const item = active();
    if (!item) return { type: "none" };
    if (!item.auth || typeof item.auth !== "object") item.auth = { type: "none" };
    return item.auth;
  }

  function setAuthVisible(type) {
    const show = {
      basic: ["auth-username-wrap", "auth-password-wrap"],
      bearer: ["auth-token-wrap"],
      apiKey: ["auth-key-wrap", "auth-value-wrap", "auth-add-to-wrap"],
      oauth2: ["auth-oauth2-wrap"],
      aws4: ["auth-awsv4-wrap"],
    };
    ["auth-username-wrap", "auth-password-wrap", "auth-token-wrap", "auth-key-wrap", "auth-value-wrap", "auth-add-to-wrap", "auth-oauth2-wrap", "auth-awsv4-wrap"].forEach((id) => {
      const el = $(id);
      if (el) el.classList.toggle("hidden", !(show[type] || []).includes(id));
    });
  }

  function fillAuthForm(item) {
    const a = item && item.auth ? item.auth : { type: "none" };
    const typeEl = $("auth-type");
    if (!typeEl) return;
    typeEl.value = a.type || "none";
    setAuthVisible(a.type || "none");
    const setVal = (id, v) => { const el = $(id); if (el) el.value = v == null ? "" : v; };
    setVal("auth-username", a.username);
    setVal("auth-password", a.password);
    setVal("auth-token", a.token);
    setVal("auth-key", a.key);
    setVal("auth-value", a.value);
    const addTo = $("auth-add-to");
    if (addTo) addTo.value = a.addTo === "query" ? "query" : "header";
    if (a.type === "oauth2") {
      const cid = $("auth-oauth-client-id");
      if (cid) cid.value = a.clientId || "";
      const authUrl = $("auth-oauth-auth-url");
      if (authUrl) authUrl.value = a.authUrl || "";
      const tokenUrl = $("auth-oauth-token-url");
      if (tokenUrl) tokenUrl.value = a.tokenUrl || "";
      const scope = $("auth-oauth-scope");
      if (scope) scope.value = a.scope || "";
      // client secret is never filled into the page — it lives in the keychain
      const secretEl = $("auth-oauth-client-secret");
      if (secretEl) secretEl.value = "";
      updateOAuthStatus();
    }
    if (a.type === "aws4") {
      setVal("auth-aws-key-id", a.accessKeyId);
      setVal("auth-aws-secret", a.secretAccessKey);
      setVal("auth-aws-session", a.sessionToken);
      setVal("auth-aws-region", a.region);
      setVal("auth-aws-service", a.service);
    }
  }

  function persistAuthFromForm() {
    const item = active();
    if (!item) return;
    const typeEl = $("auth-type");
    const type = typeEl ? typeEl.value : "none";
    const get = (id) => { const el = $(id); return el ? el.value : ""; };
    item.auth = {
      type,
      username: get("auth-username"),
      password: get("auth-password"),
      token: get("auth-token"),
      key: get("auth-key"),
      value: get("auth-value"),
      addTo: get("auth-add-to") || "header",
    };
    if (type === "oauth2") {
      item.auth.clientId = get("auth-oauth-client-id");
      item.auth.authUrl = get("auth-oauth-auth-url");
      item.auth.tokenUrl = get("auth-oauth-token-url");
      item.auth.scope = get("auth-oauth-scope");
      // clientSecret: intentionally not stored — it is kept in the OS keychain.
    }
    if (type === "aws4") {
      item.auth.accessKeyId = get("auth-aws-key-id");
      item.auth.secretAccessKey = get("auth-aws-secret");
      item.auth.sessionToken = get("auth-aws-session");
      item.auth.region = get("auth-aws-region");
      item.auth.service = get("auth-aws-service");
    }
    saveState();
  }

  function renderVarsList(item) {
    const list = $("request-vars-list");
    if (!list) return;
    list.innerHTML = "";
    const vars = item && item.vars ? item.vars : {};
    const secrets = (item && item.secretVars) || [];
    const secretSet = new Set(secrets);
    const entries = Object.entries(vars);
    const allKeys = new Set([...entries.map(([k]) => k), ...secrets]);
    if (!allKeys.size) {
      const li = document.createElement("li");
      li.className = "vars-empty muted";
      li.textContent = "Nenhuma variável nesta requisição. Use {{chave}} para referenciá-la.";
      list.appendChild(li);
      return;
    }
    for (const k of allKeys) {
      const isSecret = secretSet.has(k);
      const value = isSecret ? "" : (vars[k] == null ? "" : String(vars[k]));
      addVarRowToList(list, k, value, { secret: isSecret });
    }
  }

  /**
   * Renders one variable row. When the key is in the item's secretVars, the
   * value input is password-mode and saving goes to the OS keychain — the
   * collection only ever stores the key reference.
   */
  function addVarRowToList(list, name, value, { secret = false } = {}) {
    const li = document.createElement("li");
    li.className = "var-row" + (secret ? " secret" : "");
    if (secret) li.dataset.secret = "1";
    const kInput = document.createElement("input");
    kInput.className = "var-key";
    kInput.placeholder = "chave";
    kInput.value = name || "";
    kInput.spellcheck = false;
    kInput.autocomplete = "off";
    const vInput = document.createElement("input");
    vInput.className = "var-value";
    vInput.value = secret ? "" : (value || "");
    vInput.spellcheck = false;
    vInput.autocomplete = "off";
    const del = document.createElement("button");
    del.type = "button";
    del.className = "icon-btn";
    del.textContent = "×";
    del.title = "Remover variável";
    del.addEventListener("click", async () => {
      const item = active();
      const key = kInput.value.trim();
      if (item) {
        delete item.vars[key];
        item.secretVars = (item.secretVars || []).filter((k) => k !== key);
        // if the variable was secret, also drop it from the keychain
        if (li.dataset.secret === "1" && key) {
          try { await keychainDelete(key); } catch { /* already gone */ }
        }
      }
      renderVarsList(item);
      persistFromForm();
    });
    kInput.addEventListener("input", () => persistVarsFromForm(li));
    vInput.addEventListener("input", () => persistVarsFromForm(li));
    li.appendChild(kInput);
    li.appendChild(vInput);
    wireSecretRow(li, kInput, vInput, () => persistVarsFromForm(li));
    li.appendChild(del);
    list.appendChild(li);
  }

  function persistVarsFromForm(row) {
    const item = active();
    if (!item) return;
    const list = $("request-vars-list");
    const next = {};
    const secret = [];
    list.querySelectorAll(".var-row").forEach((li) => {
      const k = li.querySelector(".var-key").value.trim();
      if (!k) return;
      if (li.dataset.secret === "1") {
        secret.push(k);
        return; // never store the secret value in the collection
      }
      next[k] = li.querySelector(".var-value").value;
    });
    item.vars = next;
    item.secretVars = secret.length ? secret : undefined;
    saveState();
  }

  function renderTestsList(item) {
    const list = $("tests-editor-list");
    if (!list) return;
    list.innerHTML = "";
    const tests = (item && item.tests) || [];
    if (!tests.length) {
      const li = document.createElement("li");
      li.className = "tests-empty muted";
      li.textContent = "Nenhum teste configurado. Adicione pelo menos um com o botão + Teste.";
      list.appendChild(li);
      return;
    }
    tests.forEach((t) => addTestEditorRow(list, t));
  }

  function addTestEditorRow(list, test) {
    const li = document.createElement("li");
    li.className = "test-editor-row";
    li.dataset.testId = test.id || "";

    const enabled = document.createElement("input");
    enabled.type = "checkbox";
    enabled.checked = test.enabled !== false;
    enabled.title = "Habilitado";

    const target = document.createElement("select");
    target.className = "test-target";
    [["status", "Status"], ["body", "Body"], ["header", "Header"], ["json", "JSON path"]].forEach(([v, l]) => {
      const opt = document.createElement("option");
      opt.value = v;
      opt.textContent = l;
      target.appendChild(opt);
    });
    target.value = test.target || "status";

    const op = document.createElement("select");
    op.className = "test-op";

    const expected = document.createElement("input");
    expected.className = "test-expected";
    expected.placeholder = "valor esperado";
    expected.spellcheck = false;
    expected.value = test.expected == null ? "" : test.expected;

    const headerWrap = document.createElement("input");
    headerWrap.className = "test-header-input hidden";
    headerWrap.placeholder = "nome do header";
    headerWrap.spellcheck = false;
    headerWrap.value = test.header || "";

    const pathInput = document.createElement("input");
    pathInput.className = "test-path-input hidden";
    pathInput.placeholder = "ex.: data.id ($ para raiz)";
    pathInput.spellcheck = false;
    pathInput.value = test.path || "";

    const del = document.createElement("button");
    del.type = "button";
    del.className = "icon-btn";
    del.textContent = "×";
    del.title = "Remover teste";

    const fillOps = () => {
      op.innerHTML = "";
      const ops = testOpsFor(target.value);
      ops.forEach((o) => {
        const opt = document.createElement("option");
        opt.value = o;
        opt.textContent = o;
        op.appendChild(opt);
      });
      const current = test.op || ops[0];
      if (ops.includes(current)) op.value = current;
      headerWrap.classList.toggle("hidden", target.value !== "header");
      pathInput.classList.toggle("hidden", target.value !== "json");
    };
    fillOps();
    target.addEventListener("change", () => { fillOps(); persistTestsFromForm(); });

    del.addEventListener("click", () => {
      const item = active();
      if (item) {
        const id = test.id;
        item.tests = (item.tests || []).filter((t) => t.id !== id);
        renderTestsList(item);
        saveState();
      }
    });

    enabled.addEventListener("change", persistTestsFromForm);
    op.addEventListener("change", persistTestsFromForm);
    expected.addEventListener("input", persistTestsFromForm);
    headerWrap.addEventListener("input", persistTestsFromForm);
    pathInput.addEventListener("input", persistTestsFromForm);

    li.appendChild(enabled);
    li.appendChild(target);
    li.appendChild(op);
    li.appendChild(expected);
    li.appendChild(headerWrap);
    li.appendChild(pathInput);
    li.appendChild(del);
    list.appendChild(li);
  }

  function persistTestsFromForm() {
    const item = active();
    if (!item) return;
    const list = $("tests-editor-list");
    const next = [];
    list.querySelectorAll(".test-editor-row").forEach((li) => {
      const id = testIdFromRow(li);
      const old = (item.tests || []).find((t) => t.id === id) || {};
      const target = li.querySelector(".test-target").value;
      next.push({
        id: old.id || "t_" + Math.random().toString(36).slice(2, 10),
        enabled: li.querySelector("input[type=checkbox]").checked,
        target,
        op: li.querySelector(".test-op").value,
        expected: li.querySelector(".test-expected").value,
        header: target === "header" ? li.querySelector(".test-header-input").value.trim() : undefined,
        path: target === "json" ? li.querySelector(".test-path-input").value.trim() : undefined,
      });
    });
    item.tests = next;
    saveState();
  }

  function testIdFromRow(row) {
    // Rows are re-created on every edit; keep identity via a dataset marker.
    return row.dataset.testId || null;
  }

  // —— Extracts (Fase 2): response values -> environment variables ——
  function renderExtractsList(item) {
    const list = $("extracts-editor-list");
    if (!list) return;
    list.innerHTML = "";
    const extracts = (item && item.extracts) || [];
    if (!extracts.length) {
      const li = document.createElement("li");
      li.className = "tests-empty muted";
      li.textContent = "Nenhuma extração configurada.";
      list.appendChild(li);
      return;
    }
    extracts.forEach((e) => addExtractEditorRow(list, e));
  }

  function addExtractEditorRow(list, extract) {
    const li = document.createElement("li");
    li.className = "test-editor-row";
    li.dataset.extractId = extract.id || "";

    const enabled = document.createElement("input");
    enabled.type = "checkbox";
    enabled.checked = extract.enabled !== false;
    enabled.title = "Habilitado";

    const kind = document.createElement("select");
    kind.className = "extract-kind";
    [["token", "Token"], ["json", "JSON path"], ["header", "Header"], ["cookie", "Cookie"], ["status", "Status"], ["body", "Body"]].forEach(([v, l]) => {
      const opt = document.createElement("option");
      opt.value = v;
      opt.textContent = l;
      kind.appendChild(opt);
    });
    kind.value = extract.kind || "token";

    const varInput = document.createElement("input");
    varInput.className = "extract-var";
    varInput.placeholder = "nome da variável (ex.: token)";
    varInput.spellcheck = false;
    varInput.value = extract.var || "";

    const pathInput = document.createElement("input");
    pathInput.className = "extract-path";
    pathInput.placeholder = "caminho (ex.: data.token)";
    pathInput.spellcheck = false;
    pathInput.value = extract.path || "";

    const del = document.createElement("button");
    del.type = "button";
    del.className = "icon-btn";
    del.textContent = "×";
    del.title = "Remover extração";

    const usesPath = () => ["token", "json", "header", "cookie"].includes(kind.value);
    const sync = () => {
      pathInput.classList.toggle("hidden", !usesPath());
      if (kind.value === "token") pathInput.placeholder = "opcional — padrão access_token";
      else if (kind.value === "json") pathInput.placeholder = "caminho JSON (ex.: data.users.0.id)";
      else if (kind.value === "header") pathInput.placeholder = "nome do header";
      else if (kind.value === "cookie") pathInput.placeholder = "nome do cookie";
    };
    sync();

    kind.addEventListener("change", () => { sync(); persistExtractsFromForm(); });
    varInput.addEventListener("input", persistExtractsFromForm);
    pathInput.addEventListener("input", persistExtractsFromForm);
    enabled.addEventListener("change", persistExtractsFromForm);
    del.addEventListener("click", () => {
      const item = active();
      if (item) {
        item.extracts = (item.extracts || []).filter((e) => e !== extract);
        renderExtractsList(item);
        saveState();
      }
    });

    li.appendChild(enabled);
    li.appendChild(kind);
    li.appendChild(varInput);
    li.appendChild(pathInput);
    li.appendChild(del);
    list.appendChild(li);
  }

  function persistExtractsFromForm() {
    const item = active();
    if (!item) return;
    const list = $("extracts-editor-list");
    const next = [];
    list.querySelectorAll(".test-editor-row").forEach((li) => {
      const kind = li.querySelector(".extract-kind").value;
      const varName = li.querySelector(".extract-var").value.trim();
      if (!varName) return;
      next.push({
        id: li.dataset.extractId || "x_" + Math.random().toString(36).slice(2, 10),
        enabled: li.querySelector("input[type=checkbox]").checked,
        kind,
        var: varName,
        path: ["token", "json", "header", "cookie"].includes(kind) ? li.querySelector(".extract-path").value.trim() : undefined,
      });
    });
    item.extracts = next;
    saveState();
  }

  function addExtractRow() {
    const item = active();
    if (!item) return;
    if (!Array.isArray(item.extracts)) item.extracts = [];
    const extract = { id: "x_" + Math.random().toString(36).slice(2, 10), enabled: true, kind: "token", var: "", path: "" };
    item.extracts = [...item.extracts, extract];
    renderExtractsList(item);
    saveState();
  }

  // —— SSL, mTLS e Proxy (Fase 4) ——
  function sslVal(id) {
    const el = $(id);
    return el ? el.value.trim() : "";
  }

  function renderSslForm(item) {
    const ssl = item && item.ssl && typeof item.ssl === "object" ? item.ssl : {};
    const set = (id, v) => { const el = $(id); if (el) el.value = v || ""; };
    const all = $("ssl-allow-all");
    if (all) all.checked = !!ssl.allowAllCertificates;
    set("ssl-trust-path", ssl.trustStorePath);
    set("ssl-trust-pass", ssl.trustStorePassword);
    set("ssl-key-path", ssl.keyStorePath);
    set("ssl-key-pass", ssl.keyStorePassword);
    const p = ssl.proxy || {};
    set("ssl-proxy-host", p.host);
    set("ssl-proxy-port", p.port);
    set("ssl-proxy-user", p.username);
    set("ssl-proxy-pass", p.password);
  }

  function persistSslFromForm() {
    const item = active();
    if (!item) return;
    const proxy = {
      host: sslVal("ssl-proxy-host"),
      port: Number(sslVal("ssl-proxy-port")) || 0,
      username: sslVal("ssl-proxy-user"),
      password: sslVal("ssl-proxy-pass"),
    };
    const ssl = {
      allowAllCertificates: !!($("ssl-allow-all") && $("ssl-allow-all").checked),
      trustStorePath: sslVal("ssl-trust-path"),
      trustStorePassword: sslVal("ssl-trust-pass"),
      keyStorePath: sslVal("ssl-key-path"),
      keyStorePassword: sslVal("ssl-key-pass"),
      proxy: proxy.host ? proxy : null,
    };
    const empty = !ssl.allowAllCertificates && !ssl.trustStorePath && !ssl.keyStorePath && !ssl.trustStorePassword
      && !ssl.keyStorePassword && !ssl.proxy;
    item.ssl = empty ? null : ssl;
    saveState();
  }

  /** TLS payload for POST /api/send (Fase 4). */
  function sslTlsPayload(item) {
    const ssl = item && item.ssl;
    if (!ssl) return null;
    const has = ssl.allowAllCertificates || (ssl.trustStorePath || "") || (ssl.keyStorePath || "");
    if (!has) return null;
    return {
      allowAllCertificates: !!ssl.allowAllCertificates,
      trustStorePath: ssl.trustStorePath || null,
      trustStorePassword: ssl.trustStorePassword || null,
      keyStorePath: ssl.keyStorePath || null,
      keyStorePassword: ssl.keyStorePassword || null,
    };
  }

  /** Proxy payload for POST /api/send: request first, active environment as fallback. */
  function sslProxyPayload(item) {
    let p = item && item.ssl && item.ssl.proxy;
    if (!p || !p.host) {
      const env = activeEnvironment();
      p = env && env.proxy;
    }
    if (!p || !p.host) return null;
    return {
      host: p.host,
      port: Number(p.port) || 0,
      username: p.username || null,
      password: p.password || null,
    };
  }

  /** Applies server-computed extractions to the active environment variables. */
  function applyExtractedVars(data) {
    const extracted = data && data.extracted;
    if (!extracted || !Object.keys(extracted).length) return;
    const env = activeEnvironment();
    if (!env) return;
    if (!env.variables || typeof env.variables !== "object") env.variables = {};
    Object.entries(extracted).forEach(([k, v]) => { env.variables[k] = String(v); });
    saveState();
    syncEnvSelect();
  }

  function addTestRow() {
    const item = active();
    if (!item) return;
    const t = { id: "t_" + Math.random().toString(36).slice(2, 10), enabled: true, target: "status", op: "equals", expected: "200" };
    item.tests = [...(item.tests || []), t];
    const list = $("tests-editor-list");
    if (list) addTestEditorRow(list, t);
    // clear empty placeholder
    const empty = list ? list.querySelector(".tests-empty") : null;
    if (empty) empty.remove();
    saveState();
  }

  // —— Environments dialog ——
  function openEnvDialog() {
    renderEnvDialog();
    $("env-dialog").showModal();
    // Keychain status (Fase 2) — drives the secret-variable flow.
    const statusEl = $("keychain-status");
    if (statusEl) {
      statusEl.textContent = "Cofre do sistema: verificando…";
      statusEl.classList.remove("ok", "bad");
      keychainStatus().then((ok) => {
        if (ok) {
          statusEl.textContent = "Cofre do sistema: disponível — variáveis secret serão gravadas lá.";
          statusEl.classList.add("ok");
        } else {
          statusEl.textContent = "Cofre do sistema: indisponível neste sistema — variáveis secret não poderão ser salvas.";
          statusEl.classList.add("bad");
        }
      });
    }
  }

  function renderEnvDialog() {
    const env = state.environments || [];
    const sel = $("env-dialog-select");
    sel.innerHTML = "";
    const opt = document.createElement("option");
    opt.value = "";
    opt.textContent = "Sem environment ativo";
    sel.appendChild(opt);
    env.forEach((e) => {
      const o = document.createElement("option");
      o.value = e.id;
      o.textContent = e.name;
      sel.appendChild(o);
    });
    sel.value = state.activeEnvironmentId || "";

    const active = env.find((e) => e.id === state.activeEnvironmentId) || env[0] || null;
    const nameInput = $("env-name-input");
    nameInput.value = active ? active.name : "";
    const eHost = $("env-proxy-host");
    const ePort = $("env-proxy-port");
    if (eHost) eHost.value = active && active.proxy ? active.proxy.host || "" : "";
    if (ePort) ePort.value = active && active.proxy ? active.proxy.port || "" : "";
    $("env-vars-head").textContent = active ? `Variáveis — ${active.name}` : "Variáveis";
    const list = $("env-vars-list");
    list.innerHTML = "";
    if (!active) {
      const li = document.createElement("li");
      li.className = "vars-empty muted";
      li.textContent = "Crie um environment para definir variáveis como {{host}}.";
      list.appendChild(li);
    } else {
      const entries = Object.entries(active.variables || {}).filter(([k]) => !(active.secretVars || []).includes(k));
      const secretKeys = (active.secretVars || []).filter((k) => k);
      if (!entries.length && !secretKeys.length) {
        const li = document.createElement("li");
        li.className = "vars-empty muted";
        li.textContent = "Sem variáveis neste environment.";
        list.appendChild(li);
      }
      entries.forEach(([k, v]) => addEnvVarRow(list, active.id, k, v));
      secretKeys.forEach((k) => addEnvVarRow(list, active.id, k, "", { secret: true }));
    }

    const colList = $("collection-vars-list");
    colList.innerHTML = "";
    const cols = state.collectionVariables || {};
    const secretKeys = (state.collectionSecretVars || []).filter((k) => k);
    const colsEntries = Object.entries(cols).filter(([k]) => !secretKeys.includes(k));
    if (!colsEntries.length && !secretKeys.length) {
      const li = document.createElement("li");
      li.className = "vars-empty muted";
      li.textContent = "Sem variáveis de collection.";
      colList.appendChild(li);
    }
    colsEntries.forEach(([k, v]) => addCollectionVarRow(colList, k, v));
    secretKeys.forEach((k) => addCollectionVarRow(colList, k, "", { secret: true }));
  }

  /**
   * Builds the 🔒/🔓 toggle and Salvar button used by every variable row.
   * `persist` is called after any structural change (toggle, save, delete).
   */
  function wireSecretRow(li, kInput, vInput, persist, onToggle) {
    if (typeof onToggle !== "function") onToggle = () => {};
    const lock = document.createElement("button");
    lock.type = "button";
    lock.className = "icon-btn var-secret-toggle";
    lock.title = "Marcar como secret (valor fica no cofre do sistema)";
    const save = document.createElement("button");
    save.type = "button";
    save.className = "icon-btn var-secret-save";
    save.textContent = "Salvar";
    save.title = "Salvar valor no cofre do sistema";

    function sync() {
      const isSecret = li.dataset.secret === "1";
      lock.textContent = isSecret ? "🔒" : "🔓";
      save.style.display = isSecret ? "" : "none";
      vInput.type = isSecret ? "password" : "text";
      vInput.placeholder = isSecret ? "valor no cofre (não salvo)" : "valor";
    }
    if (li.dataset.secret === "1") {
      li.classList.add("secret");
      vInput.value = "";
    }
    lock.addEventListener("click", () => {
      if (li.dataset.secret === "1") {
        delete li.dataset.secret;
        li.classList.remove("secret");
        onToggle(li, false);
      } else {
        li.dataset.secret = "1";
        li.classList.add("secret");
        onToggle(li, true);
      }
      sync();
      persist();
    });
    save.addEventListener("click", async () => {
      const key = kInput.value.trim();
      const val = vInput.value;
      if (!key || !val) return;
      save.disabled = true;
      try {
        await keychainSet(key, val);
        vInput.value = "";
        save.textContent = "✓";
        save.title = "Salvo no cofre do sistema";
        save.style.color = "#10b981";
        persist();
      } catch (e) {
        save.disabled = false;
        save.textContent = "!";
        save.title = String(e.message || e);
        save.style.color = "#ef4444";
      }
    });
    vInput.addEventListener("input", () => {
      save.textContent = "Salvar";
      save.disabled = false;
      save.style.color = "";
    });
    li.appendChild(lock);
    li.appendChild(save);
    sync();
    return { lock, save };
  }

  function addEnvVarRow(list, envId, name, value, { secret = false } = {}) {
    const li = document.createElement("li");
    li.className = "var-row" + (secret ? " secret" : "");
    if (secret) li.dataset.secret = "1";
    const kInput = document.createElement("input");
    kInput.className = "var-key";
    kInput.placeholder = "chave";
    kInput.value = name || "";
    kInput.spellcheck = false;
    kInput.autocomplete = "off";
    const vInput = document.createElement("input");
    vInput.className = "var-value";
    vInput.value = secret ? "" : (value || "");
    vInput.spellcheck = false;
    vInput.autocomplete = "off";
    const del = document.createElement("button");
    del.type = "button";
    del.className = "icon-btn";
    del.textContent = "×";
    del.title = "Remover variável";
    del.addEventListener("click", async () => {
      const target = (state.environments || []).find((e) => e.id === envId);
      const key = kInput.value.trim();
      if (target) {
        delete target.variables[key];
        target.secretVars = (target.secretVars || []).filter((k) => k !== key);
      }
      if (li.dataset.secret === "1" && key) {
        try { await keychainDelete(key); } catch { /* already gone */ }
      }
      saveState();
      renderEnvDialog();
    });
    kInput.addEventListener("change", () => persistEnvVars(envId, li));
    vInput.addEventListener("change", () => persistEnvVars(envId, li));
    li.appendChild(kInput);
    li.appendChild(vInput);
    wireSecretRow(li, kInput, vInput, () => persistEnvVars(envId, li));
    li.appendChild(del);
    list.appendChild(li);
  }

  function persistEnvVars(envId) {
    const target = (state.environments || []).find((e) => e.id === envId);
    if (!target) return;
    const list = $("env-vars-list");
    const next = {};
    const secrets = [];
    list.querySelectorAll(".var-row").forEach((li) => {
      const k = li.querySelector(".var-key").value.trim();
      if (!k) return;
      if (li.dataset.secret === "1") { secrets.push(k); return; }
      next[k] = li.querySelector(".var-value").value;
    });
    target.variables = next;
    target.secretVars = secrets.length ? secrets : undefined;
    saveState();
    syncEnvSelect();
  }

  function addCollectionVarRow(list, name, value, { secret = false } = {}) {
    const li = document.createElement("li");
    li.className = "var-row" + (secret ? " secret" : "");
    if (secret) li.dataset.secret = "1";
    const kInput = document.createElement("input");
    kInput.className = "var-key";
    kInput.placeholder = "chave";
    kInput.value = name || "";
    kInput.spellcheck = false;
    kInput.autocomplete = "off";
    const vInput = document.createElement("input");
    vInput.className = "var-value";
    vInput.value = secret ? "" : (value || "");
    vInput.spellcheck = false;
    vInput.autocomplete = "off";
    const del = document.createElement("button");
    del.type = "button";
    del.className = "icon-btn";
    del.textContent = "×";
    del.title = "Remover variável";
    del.addEventListener("click", async () => {
      const key = kInput.value.trim();
      delete (state.collectionVariables || {})[key];
      state.collectionSecretVars = (state.collectionSecretVars || []).filter((k) => k !== key);
      if (li.dataset.secret === "1" && key) {
        try { await keychainDelete(key); } catch { /* already gone */ }
      }
      saveState();
      renderEnvDialog();
      syncEnvSelect();
    });
    kInput.addEventListener("change", persistCollectionVars);
    vInput.addEventListener("change", persistCollectionVars);
    li.appendChild(kInput);
    li.appendChild(vInput);
    wireSecretRow(li, kInput, vInput, persistCollectionVars);
    li.appendChild(del);
    list.appendChild(li);
  }

  function persistCollectionVars() {
    const list = $("collection-vars-list");
    const next = {};
    const secrets = [];
    list.querySelectorAll(".var-row").forEach((li) => {
      const k = li.querySelector(".var-key").value.trim();
      if (!k) return;
      if (li.dataset.secret === "1") { secrets.push(k); return; }
      next[k] = li.querySelector(".var-value").value;
    });
    state.collectionVariables = next;
    state.collectionSecretVars = secrets.length ? secrets : [];
    saveState();
  }

  function addEnvVarRowButton() {
    const env = (state.environments || []).find((e) => e.id === state.activeEnvironmentId);
    if (!env) return;
    const list = $("env-vars-list");
    const empty = list.querySelector(".vars-empty");
    if (empty) empty.remove();
    addEnvVarRow(list, env.id, "", "");
  }

  function addCollectionVarRowButton() {
    const list = $("collection-vars-list");
    const empty = list.querySelector(".vars-empty");
    if (empty) empty.remove();
    addCollectionVarRow(list, "", "");
  }

  // ————————————————————————————————————————————————
  //  End bruno-style features block
  // ————————————————————————————————————————————————

  async function send() {
    persistFromForm();
    const item = active();
    if (!item) return;
    const resolved = resolveRequestForSend(item);
    if (resolved.missing.length) {
      respMeta.textContent = "—";
      respError.textContent = `Variáveis não resolvidas: ${resolved.missing.map((n) => "{{" + n + "}}").join(", ")}`;
      respError.classList.remove("hidden");
      switchRespTab("body");
      return;
    }
    const method = resolved.method;
    const url = resolved.url;
    if (!url) {
      urlEl.focus();
      return;
    }
    sendBtn.disabled = true;
    sendBtn.textContent = "Sending…";
    respError.classList.add("hidden");
    respMeta.textContent = "Sending…";
    respMeta.classList.add("resp-meta-sending");
    respBody.textContent = "";
    renderResponsePreview(null);
    respHeaders.textContent = "";
    if (respTruncated) respTruncated.classList.add("hidden");

    const headers = resolved.headers;
    const body = resolved.body;
    const payload = {
      method,
      url,
      headers,
      body,
      followRedirects: followEl.checked,
      timeoutSeconds: 30,
      mapWindowsHost: !!(env.wsl && wslMapEl && wslMapEl.checked),
      // Fase 2 — secret variable names resolved server-side from the OS keychain.
      secretKeys: resolved.secrets || [],
      // Fase 3 — OAuth2 connection id for bearer injection.
      oauthConnectionId: item && item.auth && item.auth.type === "oauth2" ? oauthConnectionId() : null,
      // Fase 2 — response extractions saved into environment variables.
      extracts: (item.extracts || []).filter((e) => e && e.var && String(e.var).trim() && e.enabled !== false),
      // Fase 4 — TLS/mTLS and proxy (request first, active environment proxy as fallback).
      tls: sslTlsPayload(item),
      proxy: sslProxyPayload(item),
      // Fase 5 — AWS SigV4 signing + per-environment cookie jar.
      aws: item && item.auth && item.auth.type === "aws4" && item.auth.accessKeyId && item.auth.secretAccessKey
        ? {
            accessKeyId: item.auth.accessKeyId,
            secretAccessKey: item.auth.secretAccessKey,
            sessionToken: item.auth.sessionToken || null,
            region: item.auth.region || "us-east-1",
            service: item.auth.service || "execute-api",
          }
        : null,
      cookieJar: activeEnvironment() ? "env:" + activeEnvironment().id : null,
      // Fase 6 — multipart uploads e download direto para disco.
      files: item.bodyMode === "multipartForm" && (item.multipartFiles || []).length
        ? item.multipartFiles.filter((f) => f && f.base64)
        : null,
      saveTo: ($("save-to")?.value || "").trim() || null,
    };

    try {
      const res = await apiFetch("/api/send", {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify(payload),
      });
      const data = await res.json();
      lastResponse = data;
      recordHistory(item, data);
      if (data.error) {
        respError.textContent = data.error;
        respError.classList.remove("hidden");
        respMeta.textContent = `${data.elapsedMs ?? 0} ms`;
        showTestsTab([], "Requisição falhou — teste não pode ser avaliado.");
      } else {
        if (data.truncated && respTruncated) {
          respTruncated.textContent = `⚠ Resposta truncada — limite de ${Math.round((data.maxBytes || 0) / 1024 / 1024 * 100) / 100} MB; ${data.truncatedBytes} bytes omitidos.`;
          respTruncated.classList.remove("hidden");
        }
        const st = data.statusText ? ` ${data.statusText}` : "";
        const mapped = data.mappedFrom ? ` · via ${data.url}` : "";
        respMeta.textContent = `${data.status}${st} · ${data.elapsedMs} ms${mapped}`;
        if (data.savedTo) {
          respBody.textContent = `Resposta salva em: ${data.savedTo}`;
        } else if (data.bodyBase64) {
          respBody.textContent = `[binário base64]\n${data.body || ""}`;
        } else {
          renderResponseBody(data.body || "", data.contentType);
        }
        renderResponsePreview(data);
        respHeaders.textContent = (data.headers || [])
          .map((h) => `${h.name}: ${h.value}`)
          .join("\n") || "(sem headers)";
        lastTestResults = runTests(item, data);
        showTestsTab(lastTestResults);
        applyExtractedVars(data);
      }
    } catch (e) {
      respError.textContent = e.message || String(e);
      respError.classList.remove("hidden");
      respMeta.textContent = "failed";
      showTestsTab([], "Falha na comunicação com o servidor.");
    } finally {
      sendBtn.disabled = false;
      sendBtn.textContent = "Send";
      respMeta.classList.remove("resp-meta-sending");
    }
  }

  async function importOpenApi() {
    const errorEl = $("openapi-error");
    const resultEl = $("openapi-result");
    const summaryEl = $("openapi-summary");
    const listEl = $("openapi-draft-list");
    errorEl.classList.add("hidden");
    resultEl.classList.add("hidden");
    resultEl.innerHTML = "";
    const baseUrl = $("openapi-base-url").value.trim();
    const specUrl = $("openapi-url").value.trim();
    const fileInput = $("openapi-file");
    const textInput = $("openapi-text").value.trim();
    const file = fileInput && fileInput.files && fileInput.files[0];

    if (!specUrl && !file && !textInput) {
      errorEl.textContent = "Informe uma URL, um arquivo ou cole o texto da spec.";
      errorEl.classList.remove("hidden");
      return;
    }

    const payload = { baseUrl };
    if (textInput) {
      payload.specText = textInput;
    } else if (specUrl) {
      payload.specUrl = specUrl;
    } else if (file) {
      // send the file content directly — same path as pasted text
      payload.specText = await file.text();
    }

    try {
      const res = await apiFetch("/api/openapi/import", {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify(payload),
      });
      const data = await res.json();
      if (!res.ok || data.error) {
        errorEl.textContent = data.error || "Não foi possível importar.";
        errorEl.classList.remove("hidden");
        return;
      }
      const drafts = data.drafts || [];
      if (!drafts.length) {
        errorEl.textContent = "A spec não contém operações importáveis.";
        errorEl.classList.remove("hidden");
        return;
      }
      summaryEl.textContent = `${drafts.length} requisição(ões) importada(s) — escolha a pasta de destino.`;
      listEl.innerHTML = "";
      drafts.forEach((d) => {
        const li = document.createElement("li");
        li.className = "openapi-draft-item";
        const m = document.createElement("span");
        m.className = "openapi-method";
        m.textContent = (d.method || "GET").toUpperCase();
        const p = document.createElement("span");
        p.className = "muted tiny";
        p.textContent = d.name || d.url;
        li.appendChild(m);
        li.appendChild(p);
        listEl.appendChild(li);
      });
      resultEl.classList.remove("hidden");

      const choice = await promptFolder("Onde colocar as requisições importadas?");
      if (!choice.ok) return;

      for (const d of drafts) {
        const auth = d.authType === "none" ? { type: "none" } : (d.auth || { type: d.authType || "none" });
        if (d.authType === "oauth2") {
          auth.type = "oauth2";
          auth.clientId = "";
          auth.authUrl = "";
          auth.tokenUrl = "";
          auth.scope = "";
        }
        addItem({
          name: d.name || requestTitle(d.method, d.url),
          method: (d.method || "GET").toUpperCase(),
          url: d.url || "",
          headers: (d.headers || []).map((h) => ({ name: h.name, value: h.value, enabled: h.enabled !== false })),
          body: d.body || "",
          bodyMode: d.body ? "json" : "none",
          auth,
          folderId: choice.folderId,
        }, false);
      }
      state.activeId = state.items[0] ? state.items[0].id : state.activeId;
      saveState();
      renderCollection();
      const first = active();
      if (first) fillForm(first);
      $("openapi-dialog").close();
    } catch (e) {
      errorEl.textContent = e.message || String(e);
      errorEl.classList.remove("hidden");
    }
  }

  async function applyCurl() {
    curlError.classList.add("hidden");
    const curl = curlText.value.trim();
    if (!curl) {
      curlError.textContent = "Cole um comando curl.";
      curlError.classList.remove("hidden");
      return;
    }
    try {
      const res = await apiFetch("/api/import-curl", {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ curl }),
      });
      const data = await res.json();
      if (!res.ok || data.error) {
        curlError.textContent = data.error || "Não foi possível importar.";
        curlError.classList.remove("hidden");
        return;
      }
      const mode = inferBodyMode(data.headers || [], data.body || "");
      let body = data.body || "";
      if (mode === "json" && body) {
        try { body = JSON.stringify(JSON.parse(body), null, 2); } catch { /* keep */ }
      }
      const pending = {
        name: requestTitle(data.method, data.url),
        method: data.method || "GET",
        url: data.url || "",
        headers: data.headers || [],
        body,
        bodyMode: mode,
      };
      // Fecha o dialog de curl e pergunta a pasta de destino. Ao cancelar,
      // o texto do curl permanece intacto e o dialog de curl reabre.
      curlDialog.close();
      const choice = await promptFolder("Onde colocar a requisição?");
      if (!choice.ok) {
        curlDialog.showModal();
        curlText.focus();
        return;
      }
      addItem({ ...pending, folderId: choice.folderId });
      switchTab(pending.body || pending.bodyMode !== "none" ? "body" : "headers");
      curlText.value = "";
    } catch (e) {
      curlError.textContent = e.message || String(e);
      curlError.classList.remove("hidden");
    }
  }

  document.querySelectorAll(".request-pane .tab").forEach((t) => {
    t.addEventListener("click", () => switchTab(t.dataset.tab));
  });
  document.querySelectorAll(".response-pane .tab").forEach((t) => {
    t.addEventListener("click", () => switchRespTab(t.dataset.rtab));
  });

  $("btn-add-header").addEventListener("click", () => {
    addHeaderRow();
    persistFromForm();
  });
  $("multipart-file-input") && $("multipart-file-input").addEventListener("change", (e) => {
    addMultipartFiles(e.target.files);
    e.target.value = "";
  });

  $("btn-add-param").addEventListener("click", () => {
    addParamRow();
    persistFromForm();
  });
  $("btn-send").addEventListener("click", send);
  $("btn-prettify").addEventListener("click", prettify);
  $("btn-new").addEventListener("click", async () => {
    const choice = await promptFolder("Onde colocar a requisição?");
    if (!choice.ok) return;
    addItem({ name: "Untitled Request", folderId: choice.folderId });
    switchTab("headers");
  });
  $("btn-openapi") && $("btn-openapi").addEventListener("click", () => {
    $("openapi-error").classList.add("hidden");
    $("openapi-result").classList.add("hidden");
    $("openapi-file").value = "";
    $("openapi-dialog").showModal();
  });
  $("btn-openapi-import") && $("btn-openapi-import").addEventListener("click", importOpenApi);
  $("btn-curl").addEventListener("click", () => {
    curlError.classList.add("hidden");
    curlDialog.showModal();
    curlText.focus();
  });
  $("btn-curl-apply").addEventListener("click", applyCurl);
  $("btn-folder").addEventListener("click", () => {
    const name = prompt("Nome da nova pasta:", "Nova pasta");
    if (name === null) return;
    const trimmed = name.trim();
    if (!trimmed) return;
    createFolder(trimmed);
  });
  $("btn-sync").addEventListener("click", async () => {
    await loadSyncForm();
    $("sync-dialog").showModal();
  });
  $("btn-sync-save").addEventListener("click", () => saveSyncConfig());
  $("btn-sync-pull").addEventListener("click", () => syncPull());
  $("btn-sync-push").addEventListener("click", () => syncPush());

  bodyModeEl.addEventListener("change", () => {
    const mode = bodyModeEl.value;
    if (mode === "formUrlEncoded" || mode === "multipartForm") {
      if (!formParamsEl.children.length) setFormParams(parseFormBody(bodyEl.value));
    }
    applyBodyMode(mode, { syncHeader: true });
    persistFromForm();
  });

  urlEl.addEventListener("keydown", (e) => {
    if (e.key === "Enter") {
      e.preventDefault();
      send();
    }
  });
  bodyEl.addEventListener("keydown", (e) => {
    if (e.key === "Tab") {
      e.preventDefault();
      const start = bodyEl.selectionStart;
      const end = bodyEl.selectionEnd;
      bodyEl.value = bodyEl.value.slice(0, start) + "  " + bodyEl.value.slice(end);
      bodyEl.selectionStart = bodyEl.selectionEnd = start + 2;
      renderBodyHighlight();
      scheduleJsonValidation();
      persistFromForm();
    }
  });
  methodEl.addEventListener("change", () => {
    paintMethod();
    persistFromForm();
  });
  urlEl.addEventListener("input", persistFromForm);
  bodyEl.addEventListener("input", () => {
    syncGutter();
    renderBodyHighlight();
    scheduleJsonValidation();
    persistFromForm();
  });
  bodyEl.addEventListener("scroll", () => {
    syncEditorScroll();
  });
  reqNameEl.addEventListener("input", persistFromForm);
  filterEl.addEventListener("input", renderCollection);

  collectionNameEl.addEventListener("blur", () => {
    const name = collectionNameEl.textContent.trim() || "Minha collection";
    state.name = name;
    collectionNameEl.textContent = name;
    saveState();
  });
  collectionNameEl.addEventListener("keydown", (e) => {
    if (e.key === "Enter") {
      e.preventDefault();
      collectionNameEl.blur();
    }
  });

  // —— Bruno-style features wiring ——
  // Debug/test handle — exposes pure logic functions only (no state, no token).
  window.__ponto = {
    stripJsonComments, interpolate, variableValues, runOneTest, runTests,
    buildCurl, postmanRequest, detectFormat, postmanToState, nativeToState,
    resolveRequestForSend, serializeFormParams, highlightJson,
  };

  $("auth-type") && $("auth-type").addEventListener("change", () => {
    setAuthVisible($("auth-type").value);
    persistAuthFromForm();
  });
  ["auth-username", "auth-password", "auth-token", "auth-key", "auth-value", "auth-add-to",
   "auth-oauth-client-id", "auth-oauth-client-secret", "auth-oauth-auth-url", "auth-oauth-token-url", "auth-oauth-scope"].forEach((id) => {
    const el = $(id);
    if (el) el.addEventListener("input", persistAuthFromForm);
    if (el) el.addEventListener("change", persistAuthFromForm);
  });
  $("btn-oauth-connect") && $("btn-oauth-connect").addEventListener("click", connectOAuth);
  $("btn-oauth-discover") && $("btn-oauth-discover").addEventListener("click", discoverOAuth);
  $("btn-oauth-disconnect") && $("btn-oauth-disconnect").addEventListener("click", disconnectOAuth);

  $("btn-add-var") && $("btn-add-var").addEventListener("click", () => {
    const item = active();
    if (!item) return;
    if (!item.vars || typeof item.vars !== "object") item.vars = {};
    const list = $("request-vars-list");
    const empty = list.querySelector(".vars-empty");
    if (empty) empty.remove();
    addVarRowToList(list, "", "");
    persistVarsFromForm(list.querySelector(".var-row:last-child"));
  });

  $("btn-add-test") && $("btn-add-test").addEventListener("click", addTestRow);
  $("btn-add-extract") && $("btn-add-extract").addEventListener("click", addExtractRow);

  // —— Collection runner (Fase 3) ——
  let runnerEs = null;
  let runnerBusy = false;

  async function runFolder(folderId) {
    if (runnerBusy) return;
    const folder = state.folders.find((f) => f.id === folderId);
    showRunnerPanel(folder ? folder.name : "pasta");
    try {
      const res = await fetch("/api/runner/run", {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({
          folderId,
          environmentId: state.activeEnvironmentId || null,
        }),
      });
      if (!res.ok) {
        const err = await res.json().catch(() => ({}));
        setRunnerError(err.error || "Não foi possível iniciar o run.");
        return;
      }
      openRunnerStream();
    } catch (e) {
      setRunnerError(String((e && e.message) || e));
    }
  }

  function openRunnerStream() {
    if (runnerEs) { runnerEs.close(); runnerEs = null; }
    if (typeof EventSource === "undefined") { pollRunnerState(); return; }
    runnerEs = new EventSource("/api/runner/progress");
    runnerEs.addEventListener("progress", (ev) => {
      try { renderRunnerState(JSON.parse(ev.data)); } catch (_) { /* ignore */ }
    });
    runnerEs.onerror = () => {
      // stream ends when the run finishes (server closes); fall back to polling
      if (runnerEs) { runnerEs.close(); runnerEs = null; }
      pollRunnerState();
    };
  }

  async function pollRunnerState() {
    try {
      const res = await fetch("/api/runner/state");
      const data = await res.json();
      renderRunnerState(data);
      if (data.running) setTimeout(pollRunnerState, 500);
    } catch (_) { /* ignore */ }
  }

  function showRunnerPanel(folderName) {
    runnerBusy = true;
    const panel = $("runner-panel");
    if (panel) panel.classList.remove("hidden");
    $("runner-title").textContent = "▶ " + (folderName || "pasta");
    $("runner-progress").textContent = "";
    $("runner-summary").textContent = "Executando…";
    $("runner-results").innerHTML = "";
  }

  function setRunnerError(msg) {
    runnerBusy = false;
    $("runner-summary").textContent = msg;
  }

  function renderRunnerState(st) {
    if (!st) return;
    runnerBusy = !!st.running;
    $("runner-progress").textContent = st.total ? (st.index + "/" + st.total) : "";
    const results = st.results || [];
    const list = $("runner-results");
    list.innerHTML = "";
    results.forEach((r) => {
      const li = document.createElement("li");
      const failed = r.error || (r.tests || []).some((t) => t.enabled !== false && t.pass === false);
      li.className = "runner-item " + (failed ? (r.error ? "err" : "fail") : "pass");
      const nm = document.createElement("span");
      nm.className = "ri-name";
      nm.textContent = r.name || r.requestSummary || "(sem nome)";
      const meta = document.createElement("span");
      meta.className = "ri-meta";
      const bits = [];
      if (r.status) bits.push(String(r.status));
      if (typeof r.elapsedMs === "number") bits.push(r.elapsedMs + " ms");
      const failedTests = (r.tests || []).filter((t) => t.enabled !== false && t.pass === false);
      if (failedTests.length) bits.push(failedTests.length + " teste(s) reprovado(s)");
      if (r.error) bits.push("erro");
      meta.textContent = bits.join(" · ");
      li.appendChild(nm);
      li.appendChild(meta);
      if (r.error) {
        const det = document.createElement("span");
        det.className = "ri-meta";
        det.textContent = r.error;
        li.appendChild(det);
      }
      list.appendChild(li);
    });
    const done = st.total && !st.running;
    if (st.error) {
      $("runner-summary").textContent = st.error;
    } else if (st.running) {
      $("runner-summary").textContent = "Executando…";
    } else if (done) {
      const total = st.testsTotal || 0;
      const passed = st.testsPassed || 0;
      $("runner-summary").textContent = total
        ? passed + " de " + total + " testes passaram · " + results.length + " requisição(ões)"
        : results.length + " requisição(ões) executada(s)";
    }
  }

  $("btn-runner-cancel") && $("btn-runner-cancel").addEventListener("click", async () => {
    try { await fetch("/api/runner/cancel", { method: "POST" }); } catch (_) { /* ignore */ }
  });
  $("btn-runner-close") && $("btn-runner-close").addEventListener("click", () => {
    if (runnerEs) { runnerEs.close(); runnerEs = null; }
    runnerBusy = false;
    const panel = $("runner-panel");
    if (panel) panel.classList.add("hidden");
  });

  $("env-select") && $("env-select").addEventListener("change", () => {
    const v = $("env-select").value;
    state.activeEnvironmentId = v || null;
    saveState();
    syncEnvSelect();
  });

  $("btn-environments") && $("btn-environments").addEventListener("click", openEnvDialog);
  $("btn-env-new") && $("btn-env-new").addEventListener("click", () => {
    const count = (state.environments || []).length + 1;
    const env = { id: "env_" + Math.random().toString(36).slice(2, 10) + Date.now().toString(36), name: `Environment ${count}`, variables: {} };
    state.environments = [...(state.environments || []), env];
    state.activeEnvironmentId = env.id;
    saveState();
    renderEnvDialog();
    syncEnvSelect();
    setTimeout(() => {
      const nameInput = $("env-name-input");
      if (nameInput) { nameInput.focus(); nameInput.select(); }
    }, 50);
  });
  $("btn-env-delete") && $("btn-env-delete").addEventListener("click", () => {
    const cur = (state.environments || []).find((e) => e.id === state.activeEnvironmentId);
    if (!cur) return;
    if (!confirm(`Remover o environment "${cur.name}"? As variáveis dele deixarão de valer.`)) return;
    state.environments = state.environments.filter((e) => e.id !== cur.id);
    state.activeEnvironmentId = state.environments[0] ? state.environments[0].id : null;
    saveState();
    renderEnvDialog();
    syncEnvSelect();
  });
  $("env-dialog-select") && $("env-dialog-select").addEventListener("change", () => {
    state.activeEnvironmentId = $("env-dialog-select").value || null;
    saveState();
    renderEnvDialog();
    syncEnvSelect();
  });
  $("env-name-input") && $("env-name-input").addEventListener("change", () => {
    const cur = (state.environments || []).find((e) => e.id === state.activeEnvironmentId);
    if (cur) {
      const name = $("env-name-input").value.trim();
      if (name) cur.name = name;
      saveState();
      renderEnvDialog();
      syncEnvSelect();
    }
  });
  $("btn-env-add-var") && $("btn-env-add-var").addEventListener("click", addEnvVarRowButton);
  $("btn-collection-add-var") && $("btn-collection-add-var").addEventListener("click", addCollectionVarRowButton);

  // —— SSL & proxy listeners (Fase 4) ——
  ["ssl-allow-all", "ssl-trust-path", "ssl-trust-pass", "ssl-key-path", "ssl-key-pass",
    "ssl-proxy-host", "ssl-proxy-port", "ssl-proxy-user", "ssl-proxy-pass"].forEach((id) => {
    const el = $(id);
    if (!el) return;
    el.addEventListener("change", persistSslFromForm);
    if (el.tagName === "INPUT" && el.type !== "checkbox") el.addEventListener("blur", persistSslFromForm);
  });

  function persistEnvProxy() {
    const cur = (state.environments || []).find((e) => e.id === state.activeEnvironmentId)
      || (state.environments || [])[0];
    if (!cur) return;
    const host = ($("env-proxy-host") || {}).value ? $("env-proxy-host").value.trim() : "";
    const port = Number(($("env-proxy-port") || {}).value) || 0;
    cur.proxy = host ? { host, port } : null;
    saveState();
  }
  ["env-proxy-host", "env-proxy-port"].forEach((id) => {
    const el = $(id);
    if (!el) return;
    el.addEventListener("change", persistEnvProxy);
    el.addEventListener("blur", persistEnvProxy);
  });

  $("btn-curl-export") && $("btn-curl-export").addEventListener("click", openCurlExport);
  $("btn-curl-copy") && $("btn-curl-copy").addEventListener("click", () => {
    const text = $("curl-export-text").value;
    const done = () => { $("btn-curl-copy").textContent = "Copiado ✓"; setTimeout(() => { $("btn-curl-copy").textContent = "Copiar"; }, 1500); };
    if (navigator.clipboard && navigator.clipboard.writeText) {
      navigator.clipboard.writeText(text).then(done).catch(() => { $("curl-export-text").select(); });
    } else {
      $("curl-export-text").select();
    }
  });

  $("btn-history") && $("btn-history").addEventListener("click", openHistoryDialog);
  $("btn-history-clear") && $("btn-history-clear").addEventListener("click", () => {
    if (!confirm("Limpar todo o histórico?")) return;
    localStorage.removeItem(HISTORY_KEY_UI);
    openHistoryDialog();
  });

  $("btn-import-export") && $("btn-import-export").addEventListener("click", () => {
    $("import-export-dialog").showModal();
  });
  $("btn-export-json") && $("btn-export-json").addEventListener("click", () => exportCollection("ponto"));
  $("btn-export-postman") && $("btn-export-postman").addEventListener("click", () => exportCollection("postman"));
  $("btn-import-pick") && $("btn-import-pick").addEventListener("click", () => $("import-file").click());
  $("import-file") && $("import-file").addEventListener("change", (e) => {
    const file = e.target.files && e.target.files[0];
    e.target.value = "";
    if (file) importCollectionFromFile(file);
  });

  $("btn-env-close") && $("btn-env-close").addEventListener("click", () => $("env-dialog").close());
  $("btn-history-close") && $("btn-history-close").addEventListener("click", () => $("history-dialog").close());
  $("btn-export-close") && $("btn-export-close").addEventListener("click", () => $("import-export-dialog").close());
  $("btn-curl-export-close") && $("btn-curl-export-close").addEventListener("click", () => $("curl-export-dialog").close());


  // —— Monitores de disponibilidade ——
  // Rodam no servidor (background, navegador fechado podem fechar). A UI é
  // só leitura + comandos: criar/editar/pausar/retomar/executar/excluir.
  const MON_STATE_LABEL = {
    PENDING: "Pendente", HEALTHY: "Saudável", DEGRADED: "Degradado",
    DOWN: "Fora do ar", PAUSED: "Pausado",
  };
  let monitorsTimer = null;
  let monSelectedId = null;
  let monEditingId = null;
  let monSaving = false;

  function fmtPct(p) { return p == null ? "—" : `${Number(p).toFixed(1).replace(".", ",")}%`; }
  function fmtMs(v) { return v == null ? "—" : `${Math.round(Number(v))} ms`; }
  function fmtMsShort(v) { return v >= 1000 ? `${(v / 1000).toFixed(1).replace(".", ",")}s` : `${Math.round(v)}`; }
  function fmtClock(ts) { return ts ? new Date(ts).toLocaleTimeString("pt-BR", { hour12: false }) : "—"; }
  function fmtDateTime(ts) {
    return ts ? new Date(ts).toLocaleString("pt-BR", { day: "2-digit", month: "2-digit", hour: "2-digit", minute: "2-digit" }) : "—";
  }
  function fmtAgo(ts) {
    if (!ts) return "nunca";
    const s = Math.max(0, Math.round((Date.now() - ts) / 1000));
    if (s < 5) return "agora";
    if (s < 60) return `há ${s}s`;
    if (s < 3600) return `há ${Math.floor(s / 60)}min`;
    if (s < 86400) return `há ${Math.floor(s / 3600)}h`;
    return `há ${Math.floor(s / 86400)}d`;
  }
  function fmtIn(ts) {
    if (!ts) return "—";
    const s = Math.max(0, Math.round((ts - Date.now()) / 1000));
    if (s < 60) return `em ${s}s`;
    return `em ${Math.floor(s / 60)}min`;
  }

  function showMonListError(msg) {
    const el = $("mon-list-error");
    el.textContent = msg;
    el.classList.remove("hidden");
  }

  async function openMonitorsDialog() {
    $("monitors-dialog").showModal();
    monSelectedId = null;
    await refreshMonitors();
    if (monitorsTimer) clearInterval(monitorsTimer);
    monitorsTimer = setInterval(() => refreshMonitors(true), 4000);
  }

  async function refreshMonitors(quiet) {
    try {
      const res = await apiFetch("/api/monitors");
      const data = await res.json().catch(() => ({}));
      if (!res.ok) throw new Error(data.error || "Falha ao listar monitores.");
      const list = Array.isArray(data) ? data : [];
      $("mon-list-error").classList.add("hidden");
      renderMonitorsList(list);
      if (monSelectedId) {
        if (list.some((m) => m.id === monSelectedId)) await renderMonitorDetail(monSelectedId);
        else { monSelectedId = null; $("monitor-detail").classList.add("hidden"); }
      }
    } catch (e) {
      if (!quiet) showMonListError(e.message);
    }
  }

  function renderMonitorsList(list) {
    const wrap = $("monitors-list");
    wrap.innerHTML = "";
    $("mon-sync-status").textContent = list.length
      ? `${list.length} monitor(es) · atualizado ${fmtClock(Date.now())}`
      : "";
    if (!list.length) {
      wrap.innerHTML = `<p class="col-empty">Nenhum monitor ainda. Clique em “+ Novo monitor” para transformar uma requisição em verificação de disponibilidade.</p>`;
      return;
    }
    list.forEach((m) => wrap.appendChild(renderMonRow(m)));
  }

  function renderMonRow(m) {
    const row = document.createElement("div");
    row.className = "mon-row" + (m.id === monSelectedId ? " sel" : "");
    row.setAttribute("role", "listitem");
    row.dataset.id = m.id;
    const st = MON_STATE_LABEL[m.state] || m.state || "?";
    const stats = m.stats || {};
    const hasStats = (stats.total || 0) > 0;
    const meta = [];
    meta.push(hasStats
      ? `24h: ${fmtPct(stats.availabilityPct)} · média ${fmtMs(stats.avgMs)} · P95 ${fmtMs(stats.p95Ms)}`
      : "sem execuções nas últimas 24h");
    meta.push(m.lastRunAt ? `última ${fmtClock(m.lastRunAt)} (${fmtAgo(m.lastRunAt)})` : "nunca executou");
    meta.push(m.paused ? "pausado" : m.nextRunAt ? `próxima ${fmtIn(m.nextRunAt)}` : "aguardando");
    if (m.consecutiveFailures > 0) meta.push(`${m.consecutiveFailures} falha(s) seguida(s)`);
    row.innerHTML = `
      <span class="mon-dot st-${escapeHtml(String(m.state || "PENDING"))}" title="${escapeHtml(st)}"></span>
      <div class="mon-main">
        <div class="mon-name-line"><strong>${escapeHtml(m.name || "Sem nome")}</strong><span class="mon-badge st-${escapeHtml(String(m.state || "PENDING"))}">${escapeHtml(st)}</span>${m.running ? `<span class="muted tiny">executando…</span>` : ""}</div>
        <div class="muted tiny mon-req">${escapeHtml(m.requestSummary || "")}</div>
        <div class="muted tiny mon-meta">${escapeHtml(meta.join(" · "))}</div>
      </div>
      <div class="mon-actions"></div>`;
    const actions = row.querySelector(".mon-actions");
    const mk = (label, title, fn, disabled) => {
      const b = document.createElement("button");
      b.type = "button";
      b.className = "btn ghost sm";
      b.textContent = label;
      b.title = title;
      if (disabled) b.disabled = true;
      b.addEventListener("click", (e) => { e.stopPropagation(); fn(); });
      actions.appendChild(b);
    };
    mk("▶", m.running ? "Já está em execução" : "Executar agora", () => monRun(m.id), Boolean(m.running || m.paused));
    if (m.paused) mk("Retomar", "Retomar agendamento", () => monAction(m.id, "resume"));
    else mk("⏸", "Pausar agendamento", () => monAction(m.id, "pause"));
    mk("✎", "Editar", () => openMonitorEditor(m));
    mk("🗑", "Excluir monitor e histórico", () => monDelete(m));
    row.addEventListener("click", () => selectMonitor(m.id));
    return row;
  }

  async function monAction(id, action) {
    try {
      const res = await apiFetch(`/api/monitors/${encodeURIComponent(id)}/${action}`, { method: "POST" });
      const data = await res.json().catch(() => ({}));
      if (!res.ok) throw new Error(data.error || "Falha.");
      await refreshMonitors(true);
    } catch (e) {
      showMonListError(e.message);
    }
  }

  async function monRun(id) {
    try {
      const res = await apiFetch(`/api/monitors/${encodeURIComponent(id)}/run`, { method: "POST" });
      const data = await res.json().catch(() => ({}));
      if (!res.ok) throw new Error(data.error || "Falha ao executar.");
      await refreshMonitors(true);
    } catch (e) {
      showMonListError(e.message);
    }
  }

  async function monDelete(m) {
    if (!confirm(`Excluir o monitor “${m.name || m.id}” e todo o histórico?`)) return;
    try {
      const res = await apiFetch(`/api/monitors/${encodeURIComponent(m.id)}`, { method: "DELETE" });
      const data = await res.json().catch(() => ({}));
      if (!res.ok) throw new Error(data.error || "Falha ao excluir.");
      if (monSelectedId === m.id) { monSelectedId = null; $("monitor-detail").classList.add("hidden"); }
      await refreshMonitors(true);
    } catch (e) {
      showMonListError(e.message);
    }
  }

  function selectMonitor(id) {
    monSelectedId = id;
    document.querySelectorAll("#monitors-list .mon-row").forEach((r) => {
      r.classList.toggle("sel", r.dataset.id === id);
    });
    renderMonitorDetail(id);
  }

  async function renderMonitorDetail(id) {
    const errEl = $("mon-detail-error");
    errEl.classList.add("hidden");
    try {
      const enc = encodeURIComponent(id);
      const [vRes, hRes, iRes] = await Promise.all([
        apiFetch(`/api/monitors/${enc}`),
        apiFetch(`/api/monitors/${enc}/history?limit=60`),
        apiFetch(`/api/monitors/${enc}/incidents`),
      ]);
      if (!vRes.ok) throw new Error((await vRes.json().catch(() => ({}))).error || "Falha ao carregar monitor.");
      const view = await vRes.json();
      const history = hRes.ok ? (await hRes.json().catch(() => [])) : [];
      const incidents = iRes.ok ? (await iRes.json().catch(() => [])) : [];
      fillMonDetail(view, Array.isArray(history) ? history : [], Array.isArray(incidents) ? incidents : []);
      $("monitor-detail").classList.remove("hidden");
    } catch (e) {
      errEl.textContent = e.message;
      errEl.classList.remove("hidden");
    }
  }

  function fillMonDetail(view, history, incidents) {
    $("mon-detail-name").textContent = view.name || "Sem nome";
    const badge = $("mon-detail-badge");
    const st = MON_STATE_LABEL[view.state] || view.state;
    badge.textContent = st;
    badge.className = `mon-badge st-${escapeHtml(String(view.state || "PENDING"))}`;
    const cfg = [];
    cfg.push(`intervalo ${view.intervalSeconds}s`);
    cfg.push(`timeout ${view.timeoutSeconds}s`);
    cfg.push(`espera HTTP ${view.expectedStatus}`);
    cfg.push(`máx ${fmtMs(view.maxResponseMs)}`);
    cfg.push(`${view.failureThreshold} falha(s) p/ DOWN`);
    if (view.jsonPath) cfg.push(`JSON: ${view.jsonPath} = ${view.jsonExpect == null ? "" : view.jsonExpect}`);
    if (view.consecutiveFailures > 0) cfg.push(`${view.consecutiveFailures} falha(s) consecutiva(s) agora`);
    $("mon-detail-summary").textContent = `${view.requestSummary || ""} — ${cfg.join(" · ")}`;

    const stats = view.stats || {};
    const hasStats = (stats.total || 0) > 0;
    $("mon-st-avail").textContent = hasStats ? fmtPct(stats.availabilityPct) : "—";
    $("mon-st-avg").textContent = hasStats ? fmtMs(stats.avgMs) : "—";
    $("mon-st-p95").textContent = hasStats ? fmtMs(stats.p95Ms) : "—";
    $("mon-st-runs").textContent = String(stats.total || 0);

    drawLatencyChart($("mon-chart"), history.slice().reverse(), view.maxResponseMs);

    const incEl = $("mon-incidents");
    incEl.innerHTML = "";
    if (!incidents.length) {
      incEl.innerHTML = `<li class="muted tiny">Nenhum incidente registrado.</li>`;
    } else {
      incidents.forEach((i) => {
        const li = document.createElement("li");
        li.className = "mon-inc-item";
        const period = i.endedAt ? `${fmtDateTime(i.startedAt)} → ${fmtDateTime(i.endedAt)}` : `${fmtDateTime(i.startedAt)} → em aberto`;
        li.innerHTML = `<span class="mon-inc-dot${i.endedAt ? "" : " open"}"></span><span class="muted tiny">${escapeHtml(period)}</span><span class="tiny">${escapeHtml(i.reason || "indisponível")}</span>`;
        incEl.appendChild(li);
      });
    }

    const histEl = $("mon-history");
    histEl.innerHTML = "";
    if (!history.length) {
      histEl.innerHTML = `<li class="muted tiny">Sem execuções ainda.</li>`;
    } else {
      history.slice(0, 30).forEach((r) => {
        const li = document.createElement("li");
        li.className = "mon-hist-item" + (r.ok ? (r.slow ? " slow" : "") : " fail");
        const status = r.status == null ? "—" : String(r.status);
        const bits = [fmtClock(r.at), status, fmtMs(r.elapsedMs)];
        if (r.validation && r.validation !== "skip") bits.push(`JSON ${escapeHtml(r.validation)}`);
        if (r.error) bits.push(escapeHtml(String(r.error).slice(0, 80)));
        li.innerHTML = `<span class="tiny mono">${escapeHtml(bits.join(" · "))}</span>`;
        histEl.appendChild(li);
      });
    }
  }

  function drawLatencyChart(canvas, runs, maxMs) {
    const emptyEl = $("mon-chart-empty");
    if (!runs || !runs.length) {
      canvas.classList.add("hidden");
      emptyEl.classList.remove("hidden");
      return;
    }
    canvas.classList.remove("hidden");
    emptyEl.classList.add("hidden");
    const dpr = window.devicePixelRatio || 1;
    const W = Math.max(220, canvas.clientWidth || (canvas.parentElement ? canvas.parentElement.clientWidth : 300));
    const H = 110;
    canvas.width = Math.round(W * dpr);
    canvas.height = Math.round(H * dpr);
    canvas.style.width = `${W}px`;
    canvas.style.height = `${H}px`;
    const ctx = canvas.getContext("2d");
    if (!ctx) return;
    ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
    ctx.clearRect(0, 0, W, H);
    const padL = 36, padR = 6, padT = 8, padB = 16;
    const plotW = W - padL - padR, plotH = H - padT - padB;
    let maxV = Math.max(Number(maxMs) || 0, 1);
    runs.forEach((r) => { maxV = Math.max(maxV, Number(r.elapsedMs) || 0); });
    maxV *= 1.15;
    ctx.font = "9px -apple-system, sans-serif";
    [0, 0.5, 1].forEach((f) => {
      const y = padT + plotH * (1 - f);
      ctx.strokeStyle = "#e5e5ea";
      ctx.lineWidth = 1;
      ctx.beginPath();
      ctx.moveTo(padL, y);
      ctx.lineTo(W - padR, y);
      ctx.stroke();
      ctx.fillStyle = "#6e6e73";
      ctx.fillText(fmtMsShort(maxV * f), 4, y + 3);
    });
    if (Number(maxMs) > 0 && Number(maxMs) < maxV) {
      const y = padT + plotH * (1 - Number(maxMs) / maxV);
      ctx.strokeStyle = "#e41c15";
      ctx.setLineDash([4, 3]);
      ctx.beginPath();
      ctx.moveTo(padL, y);
      ctx.lineTo(W - padR, y);
      ctx.stroke();
      ctx.setLineDash([]);
    }
    const n = runs.length;
    const slot = plotW / n;
    const bw = Math.max(2, Math.min(14, slot - 2));
    runs.forEach((r, i) => {
      const v = Number(r.elapsedMs) || 0;
      const h = Math.max(1.5, plotH * (v / maxV));
      const x = padL + i * slot + (slot - bw) / 2;
      const y = padT + plotH - h;
      ctx.fillStyle = !r.ok ? "#e41c15" : r.slow ? "#b45309" : "#248a3d";
      ctx.fillRect(x, y, bw, h);
    });
    ctx.fillStyle = "#6e6e73";
    ctx.fillText(`últimas ${n} execuções (vermelho = limite de ${fmtMs(maxMs)})`, padL, H - 4);
  }

  function populateMonItemSelect(selectedId) {
    const sel = $("mon-src-item");
    sel.innerHTML = "";
    if (!state.items.length) {
      const opt = document.createElement("option");
      opt.value = "";
      opt.textContent = "(nenhuma requisição na collection)";
      sel.appendChild(opt);
      return;
    }
    state.items.forEach((it) => {
      const opt = document.createElement("option");
      opt.value = it.id;
      opt.textContent = `${it.method || "GET"} · ${it.name || "Sem nome"}`;
      sel.appendChild(opt);
    });
    if (selectedId && state.items.some((i) => i.id === selectedId)) sel.value = selectedId;
    else if (state.activeId && state.items.some((i) => i.id === state.activeId)) sel.value = state.activeId;
  }

  function toggleMonSrcMode() {
    const manual = $("mon-src-mode").value === "manual";
    $("mon-src-collection").classList.toggle("hidden", manual);
    $("mon-src-manual").classList.toggle("hidden", !manual);
  }

  function openMonitorEditor(monitor) {
    monEditingId = monitor ? monitor.id : null;
    $("mon-editor-title").textContent = monitor ? "Editar monitor" : "Novo monitor";
    $("mon-editor-error").classList.add("hidden");
    populateMonItemSelect(monitor && monitor.sourceItemId ? monitor.sourceItemId : null);
    if (monitor) {
      $("mon-name").value = monitor.name || "";
      $("mon-interval").value = monitor.intervalSeconds != null ? monitor.intervalSeconds : 60;
      $("mon-timeout").value = monitor.timeoutSeconds != null ? monitor.timeoutSeconds : 30;
      $("mon-status").value = monitor.expectedStatus != null ? monitor.expectedStatus : 200;
      $("mon-maxms").value = monitor.maxResponseMs != null ? monitor.maxResponseMs : 5000;
      $("mon-threshold").value = monitor.failureThreshold != null ? monitor.failureThreshold : 3;
      $("mon-json-path").value = monitor.jsonPath || "";
      $("mon-json-expect").value = monitor.jsonExpect || "";
      $("mon-json-details").open = Boolean(monitor.jsonPath || monitor.jsonExpect);
      if (monitor.sourceItemId) {
        $("mon-src-mode").value = "collection";
        $("mon-src-hint").textContent = "O monitor usa um snapshot da requisição — edições posteriores no item não o afetam.";
      } else {
        $("mon-src-mode").value = "manual";
        const sum = String(monitor.requestSummary || "");
        const sp = sum.indexOf(" ");
        $("mon-manual-method").value = sp > 0 ? sum.slice(0, sp) : "GET";
        $("mon-manual-url").value = sp > 0 ? sum.slice(sp + 1) : "";
        $("mon-src-hint").textContent = "Monitor manual: ao salvar, a requisição é reconstruída com método + URL.";
      }
    } else {
      $("mon-name").value = "";
      $("mon-interval").value = 60;
      $("mon-timeout").value = 30;
      $("mon-status").value = 200;
      $("mon-maxms").value = 5000;
      $("mon-threshold").value = 3;
      $("mon-json-path").value = "";
      $("mon-json-expect").value = "";
      $("mon-json-details").open = false;
      $("mon-src-mode").value = "collection";
      $("mon-src-hint").textContent = "O monitor guarda um snapshot da requisição — edições posteriores no item não o afetam. Variáveis, auth e environment ativo são resolvidos em cada execução.";
    }
    toggleMonSrcMode();
    $("monitor-editor-dialog").showModal();
  }

  async function saveMonitorFromEditor() {
    if (monSaving) return;
    const errEl = $("mon-editor-error");
    errEl.classList.add("hidden");
    const name = $("mon-name").value.trim();
    if (!name) { errEl.textContent = "Nome é obrigatório."; errEl.classList.remove("hidden"); return; }
    const mode = $("mon-src-mode").value;
    const num = (id) => {
      const v = String($(id).value).trim();
      if (!v) return null;
      const n = Number(v);
      return Number.isFinite(n) ? n : undefined;
    };
    const interval = num("mon-interval");
    const timeout = num("mon-timeout");
    const status = num("mon-status");
    const maxms = num("mon-maxms");
    const threshold = num("mon-threshold");
    if (interval === undefined || timeout === undefined || status === undefined || maxms === undefined || threshold === undefined) {
      errEl.textContent = "Os campos numéricos devem conter números válidos.";
      errEl.classList.remove("hidden");
      return;
    }
    const input = {
      name,
      intervalSeconds: interval,
      timeoutSeconds: timeout,
      expectedStatus: status,
      maxResponseMs: maxms,
      failureThreshold: threshold,
      jsonPath: $("mon-json-path").value.trim() || null,
      jsonExpect: $("mon-json-expect").value.trim() || null,
    };
    if (mode === "collection") {
      const itemId = $("mon-src-item").value;
      if (!itemId) { errEl.textContent = "Selecione a requisição de origem."; errEl.classList.remove("hidden"); return; }
      input.sourceItemId = itemId;
    } else {
      const url = $("mon-manual-url").value.trim();
      if (!url) { errEl.textContent = "URL é obrigatória."; errEl.classList.remove("hidden"); return; }
      input.request = { method: $("mon-manual-method").value, url };
    }
    monSaving = true;
    try {
      const res = await apiFetch(monEditingId ? `/api/monitors/${encodeURIComponent(monEditingId)}` : "/api/monitors", {
        method: monEditingId ? "PUT" : "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify(input),
      });
      const data = await res.json().catch(() => ({}));
      if (!res.ok) throw new Error(data.error || "Falha ao salvar monitor.");
      $("monitor-editor-dialog").close();
      if (data && data.id) monSelectedId = data.id;
      await refreshMonitors();
    } catch (e) {
      errEl.textContent = e.message;
      errEl.classList.remove("hidden");
    } finally {
      monSaving = false;
    }
  }

  $("btn-monitors") && $("btn-monitors").addEventListener("click", openMonitorsDialog);
  $("monitors-dialog") && $("monitors-dialog").addEventListener("close", () => {
    if (monitorsTimer) { clearInterval(monitorsTimer); monitorsTimer = null; }
  });
  $("btn-mon-new") && $("btn-mon-new").addEventListener("click", () => openMonitorEditor(null));
  $("mon-src-mode") && $("mon-src-mode").addEventListener("change", toggleMonSrcMode);
  $("btn-mon-save") && $("btn-mon-save").addEventListener("click", (e) => { e.preventDefault(); saveMonitorFromEditor(); });
  $("mon-editor-form") && $("mon-editor-form").addEventListener("keydown", (e) => {
    // Enter em campo de texto salva (o submit implícito cairia no Cancelar).
    if (e.key === "Enter" && e.target && e.target.tagName === "INPUT") {
      e.preventDefault();
      saveMonitorFromEditor();
    }
  });

  // —— resizable panels (persisted in localStorage) ——
  const loadStored = (k, d) => { try { const v = Number(localStorage.getItem(k)); return Number.isFinite(v) && v > 0 ? v : d; } catch { return d; } };
  const storeStored = (k, v) => { try { localStorage.setItem(k, String(Math.round(v))); } catch { /* ignore */ } };

  const sidebarResizer = $("sidebar-resizer");
  const paneResizer = $("pane-resizer");
  const paneSplit = document.querySelector(".pane-split");

  const applySidebarWidth = (w) => {
    const clamped = Math.min(480, Math.max(200, w));
    document.documentElement.style.setProperty("--sidebar-w", `${clamped}px`);
    storeStored("ponto-http-sidebar-w", clamped);
  };
  const applyPaneTop = (pct) => {
    const clamped = Math.min(78, Math.max(22, pct));
    document.documentElement.style.setProperty("--pane-top", `${clamped}%`);
    storeStored("ponto-http-pane-top", clamped);
  };

  function attachDrag(el, { axis, onStart, onMove }) {
    if (!el) return;
    el.addEventListener("pointerdown", (e) => {
      e.preventDefault();
      const isX = axis === "x";
      const startPos = isX ? e.clientX : e.clientY;
      const ctx = onStart ? onStart() : {};
      document.body.classList.add(isX ? "resizing-v" : "resizing-h");
      el.classList.add("dragging");
      const move = (ev) => {
        const pos = isX ? ev.clientX : ev.clientY;
        onMove(pos - startPos, ctx);
      };
      const up = () => {
        el.classList.remove("dragging");
        document.body.classList.remove("resizing-v", "resizing-h");
        window.removeEventListener("pointermove", move);
        window.removeEventListener("pointerup", up);
      };
      window.addEventListener("pointermove", move);
      window.addEventListener("pointerup", up);
    });
  }

  if (sidebarResizer) {
    applySidebarWidth(loadStored("ponto-http-sidebar-w", 300));
    attachDrag(sidebarResizer, {
      axis: "x",
      onStart: () => ({ startW: parseInt(getComputedStyle(document.documentElement).getPropertyValue("--sidebar-w")) || 300 }),
      onMove: (delta, { startW }) => applySidebarWidth(startW + delta),
    });
  }
  if (paneResizer && paneSplit) {
    applyPaneTop(loadStored("ponto-http-pane-top", 50));
    attachDrag(paneResizer, {
      axis: "y",
      onStart: () => ({ h: paneSplit.getBoundingClientRect().height, top: parseFloat(getComputedStyle(document.documentElement).getPropertyValue("--pane-top")) || 50 }),
      onMove: (delta, { h, top }) => applyPaneTop(top + (delta / h) * 100),
    });
  }

  paintMethod();
  loadEnv();
  bootstrapCollection().then(() => {
    const current = active() || state.items[0];
    if (current) {
      state.activeId = current.id;
      fillForm(current);
    }
    renderCollection();
  });
})();
