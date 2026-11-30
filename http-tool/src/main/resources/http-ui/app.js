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
      environments: [], activeEnvironmentId: null, collectionVariables: {},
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
    });
    const envIds = new Set(raw.environments.map((e) => e.id));
    if (!envIds.has(raw.activeEnvironmentId)) raw.activeEnvironmentId = raw.environments[0] ? raw.environments[0].id : null;
    if (!raw.collectionVariables || typeof raw.collectionVariables !== "object") raw.collectionVariables = {};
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
      if (!it.vars || typeof it.vars !== "object") it.vars = {};
    });
    const activeId = raw.items.some((i) => i.id === raw.activeId) ? raw.activeId : raw.items[0].id;
    return {
      name: raw.name || "Minha collection",
      activeId,
      items: raw.items,
      folders: raw.folders,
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
    // Prefer Ponto DB when sync is configured (download from pitunnel / server).
    try {
      const remoteMeta = await apiFetch("/api/remote").then((r) => r.json());
      if (remoteMeta.configured) {
        const res = await apiFetch("/api/remote/pull", { method: "POST" });
        const data = await res.json();
        if (res.ok && Array.isArray(data.items)) {
          remoteRevision = data.revision || 0;
          state = normalizeState(data);
          bootstrapped = true;
          try { localStorage.setItem(STORE_KEY, JSON.stringify(state)); } catch { /* ignore */ }
          const item = active();
          if (item) fillForm(item);
          renderCollection();
          syncTimer = setInterval(() => {
            if (document.hidden) return;
            pullRemote();
          }, 2000);
          return;
        }
      }
    } catch { /* fall through to local */ }

    let loaded = await pullRemote({ force: true });
    if (!loaded) {
      const legacy = localLegacyState();
      if (legacy) {
        state = legacy;
        bootstrapped = true;
        await pushRemote();
        const item = active();
        if (item) fillForm(item);
        renderCollection();
      } else {
        state = emptyState();
        bootstrapped = true;
        await pushRemote();
        fillForm(state.items[0]);
        renderCollection();
      }
    } else {
      bootstrapped = true;
    }
    syncTimer = setInterval(() => {
      if (document.hidden) return;
      pullRemote();
    }, 2000);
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
      keepScreenEl.checked = !!data.active;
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
    // Precedence: request > environment > collection
    const out = new Map();
    const col = state.collectionVariables;
    if (col && typeof col === "object") Object.entries(col).forEach(([k, v]) => { if (k) out.set(k, String(v)); });
    const env = activeEnvironment();
    if (env && env.variables && typeof env.variables === "object") {
      Object.entries(env.variables).forEach(([k, v]) => { if (k) out.set(k, String(v)); });
    }
    const req = item && item.vars;
    if (req && typeof req === "object") {
      Object.entries(req).forEach(([k, v]) => { if (k) out.set(k, String(v)); });
    }
    return out;
  }

  /** Interpolates {{var}} placeholders. Returns { text, missing: [names] }. */
  function interpolate(text, item) {
    if (text == null) return { text: "", missing: [] };
    const vals = variableValues(item);
    const missing = new Set();
    const out = String(text).replace(VAR_RE, (m, name) => {
      if (vals.has(name)) return vals.get(name);
      missing.add(name);
      return m;
    });
    return { text: out, missing: [...missing] };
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
    for (const t of [u.text, b.text, ...hs.map((h) => h.name), ...hs.map((h) => h.value)]) {
      for (const m of t.matchAll(VAR_RE)) missing.add(m[1]);
    }
    return { url: u.text, headers: hs, body: b.text, missing: [...missing] };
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
    return { method, url, headers, body, missing: interpolated.missing };
  }

  function currentBodyForSendFor(item) {
    if (item.bodyMode === "formUrlEncoded" || item.bodyMode === "multipartForm") {
      return serializeFormParams(item.formParams || []);
    }
    if (item.bodyMode === "none") return "";
    return item.body || "";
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
      hist.unshift({
        id: "h_" + Math.random().toString(36).slice(2, 10),
        name: item.name || requestTitle(item.method, item.url),
        method: item.method,
        url: item.url,
        status: data.status,
        elapsedMs: data.elapsedMs,
        time: Date.now(),
        snapshot: {
          method: item.method, url: item.url, headers: item.headers,
          body: item.body, bodyMode: item.bodyMode, formParams: item.formParams,
          auth: item.auth ? { ...item.auth } : undefined,
          vars: item.vars ? { ...item.vars } : undefined,
        },
      });
      if (hist.length > 30) hist.length = 30;
      localStorage.setItem(HISTORY_KEY_UI, JSON.stringify(hist));
    } catch { /* quota */ }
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
        meta.textContent = `${d.toLocaleTimeString("pt-BR", { hour: "2-digit", minute: "2-digit" })} · ${h.status || "?"} · ${h.elapsedMs || 0} ms`;
        const restore = document.createElement("button");
        restore.type = "button";
        restore.className = "btn ghost sm";
        restore.textContent = "Restaurar";
        restore.addEventListener("click", () => {
          if (h.snapshot) addItem({ name: h.name, ...h.snapshot, folderId: null });
          $("history-dialog").close();
        });
        li.appendChild(m);
        li.appendChild(url);
        li.appendChild(meta);
        li.appendChild(restore);
        list.appendChild(li);
      });
    }
    $("history-dialog").showModal();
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
        if (v && v.key) env.collectionVariables[v.key] = String(v.value == null ? "" : v.value);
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
    };
    ["auth-username-wrap", "auth-password-wrap", "auth-token-wrap", "auth-key-wrap", "auth-value-wrap", "auth-add-to-wrap"].forEach((id) => {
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
    saveState();
  }

  function renderVarsList(item) {
    const list = $("request-vars-list");
    if (!list) return;
    list.innerHTML = "";
    const vars = item && item.vars ? item.vars : {};
    const entries = Object.entries(vars);
    if (!entries.length) {
      const li = document.createElement("li");
      li.className = "vars-empty muted";
      li.textContent = "Nenhuma variável nesta requisição. Use {{chave}} para referenciá-la.";
      list.appendChild(li);
      return;
    }
    entries.forEach(([k, v]) => addVarRowToList(list, k, v));
  }

  function addVarRowToList(list, name, value) {
    const li = document.createElement("li");
    li.className = "var-row";
    const kInput = document.createElement("input");
    kInput.className = "var-key";
    kInput.placeholder = "chave";
    kInput.value = name || "";
    kInput.spellcheck = false;
    const vInput = document.createElement("input");
    vInput.className = "var-value";
    vInput.placeholder = "valor";
    vInput.value = value || "";
    vInput.spellcheck = false;
    const del = document.createElement("button");
    del.type = "button";
    del.className = "icon-btn";
    del.textContent = "×";
    del.title = "Remover variável";
    del.addEventListener("click", () => {
      const item = active();
      if (item) delete item.vars[kInput.value.trim()];
      renderVarsList(item);
      persistFromForm();
    });
    kInput.addEventListener("input", () => persistVarsFromForm(li));
    vInput.addEventListener("input", () => persistVarsFromForm(li));
    li.appendChild(kInput);
    li.appendChild(vInput);
    li.appendChild(del);
    list.appendChild(li);
  }

  function persistVarsFromForm(row) {
    const item = active();
    if (!item) return;
    const list = $("request-vars-list");
    const next = {};
    list.querySelectorAll(".var-row").forEach((li) => {
      const k = li.querySelector(".var-key").value.trim();
      const v = li.querySelector(".var-value").value;
      if (k) next[k] = v;
    });
    item.vars = next;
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
    $("env-vars-head").textContent = active ? `Variáveis — ${active.name}` : "Variáveis";
    const list = $("env-vars-list");
    list.innerHTML = "";
    if (!active) {
      const li = document.createElement("li");
      li.className = "vars-empty muted";
      li.textContent = "Crie um environment para definir variáveis como {{host}}.";
      list.appendChild(li);
    } else {
      const entries = Object.entries(active.variables || {});
      if (!entries.length) {
        const li = document.createElement("li");
        li.className = "vars-empty muted";
        li.textContent = "Sem variáveis neste environment.";
        list.appendChild(li);
      }
      entries.forEach(([k, v]) => addEnvVarRow(list, active.id, k, v));
    }

    const colList = $("collection-vars-list");
    colList.innerHTML = "";
    const cols = state.collectionVariables || {};
    const colsEntries = Object.entries(cols);
    if (!colsEntries.length) {
      const li = document.createElement("li");
      li.className = "vars-empty muted";
      li.textContent = "Sem variáveis de collection.";
      colList.appendChild(li);
    }
    colsEntries.forEach(([k, v]) => addCollectionVarRow(colList, k, v));
  }

  function addEnvVarRow(list, envId, name, value) {
    const li = document.createElement("li");
    li.className = "var-row";
    const kInput = document.createElement("input");
    kInput.className = "var-key";
    kInput.placeholder = "chave";
    kInput.value = name || "";
    kInput.spellcheck = false;
    const vInput = document.createElement("input");
    vInput.className = "var-value";
    vInput.placeholder = "valor";
    vInput.value = value || "";
    vInput.spellcheck = false;
    const del = document.createElement("button");
    del.type = "button";
    del.className = "icon-btn";
    del.textContent = "×";
    del.title = "Remover variável";
    del.addEventListener("click", () => {
      const target = (state.environments || []).find((e) => e.id === envId);
      if (target) delete target.variables[kInput.value.trim()];
      saveState();
      renderEnvDialog();
    });
    kInput.addEventListener("change", () => persistEnvVars(envId, li));
    vInput.addEventListener("change", () => persistEnvVars(envId, li));
    li.appendChild(kInput);
    li.appendChild(vInput);
    li.appendChild(del);
    list.appendChild(li);
  }

  function persistEnvVars(envId) {
    const target = (state.environments || []).find((e) => e.id === envId);
    if (!target) return;
    const list = $("env-vars-list");
    const next = {};
    list.querySelectorAll(".var-row").forEach((li) => {
      const k = li.querySelector(".var-key").value.trim();
      const v = li.querySelector(".var-value").value;
      if (k) next[k] = v;
    });
    target.variables = next;
    saveState();
    syncEnvSelect();
  }

  function addCollectionVarRow(list, name, value) {
    const li = document.createElement("li");
    li.className = "var-row";
    const kInput = document.createElement("input");
    kInput.className = "var-key";
    kInput.placeholder = "chave";
    kInput.value = name || "";
    kInput.spellcheck = false;
    const vInput = document.createElement("input");
    vInput.className = "var-value";
    vInput.placeholder = "valor";
    vInput.value = value || "";
    vInput.spellcheck = false;
    const del = document.createElement("button");
    del.type = "button";
    del.className = "icon-btn";
    del.textContent = "×";
    del.title = "Remover variável";
    del.addEventListener("click", () => {
      delete (state.collectionVariables || {})[kInput.value.trim()];
      saveState();
      renderEnvDialog();
      syncEnvSelect();
    });
    kInput.addEventListener("change", persistCollectionVars);
    vInput.addEventListener("change", persistCollectionVars);
    li.appendChild(kInput);
    li.appendChild(vInput);
    li.appendChild(del);
    list.appendChild(li);
  }

  function persistCollectionVars() {
    const list = $("collection-vars-list");
    const next = {};
    list.querySelectorAll(".var-row").forEach((li) => {
      const k = li.querySelector(".var-key").value.trim();
      const v = li.querySelector(".var-value").value;
      if (k) next[k] = v;
    });
    state.collectionVariables = next;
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
    respError.classList.add("hidden");
    respMeta.textContent = "Sending…";
    respBody.textContent = "";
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
        if (data.bodyBase64) {
          respBody.textContent = `[binário base64]\n${data.body || ""}`;
        } else {
          renderResponseBody(data.body || "", data.contentType);
        }
        respHeaders.textContent = (data.headers || [])
          .map((h) => `${h.name}: ${h.value}`)
          .join("\n") || "(sem headers)";
        lastTestResults = runTests(item, data);
        showTestsTab(lastTestResults);
      }
    } catch (e) {
      respError.textContent = e.message || String(e);
      respError.classList.remove("hidden");
      respMeta.textContent = "failed";
      showTestsTab([], "Falha na comunicação com o servidor.");
    } finally {
      sendBtn.disabled = false;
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
  ["auth-username", "auth-password", "auth-token", "auth-key", "auth-value", "auth-add-to"].forEach((id) => {
    const el = $(id);
    if (el) el.addEventListener("input", persistAuthFromForm);
    if (el) el.addEventListener("change", persistAuthFromForm);
  });

  $("btn-add-var") && $("btn-add-var").addEventListener("click", () => {
    const item = active();
    if (!item) return;
    if (!item.vars || typeof item.vars !== "object") item.vars = {};
    item.vars = { ...item.vars, "": "" }; // marker rows are rendered from object
    renderVarsList({ ...item, vars: Object.fromEntries(Object.entries(item.vars).filter(([k]) => k)) });
    addVarRowToList($("request-vars-list"), "", "");
    persistVarsFromForm();
  });

  $("btn-add-test") && $("btn-add-test").addEventListener("click", addTestRow);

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
