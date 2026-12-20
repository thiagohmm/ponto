(() => {
  "use strict";

  const TOKEN = window.__PONTO_TOKEN__ || "";
  const $ = (id) => document.getElementById(id);

  const state = {
    monitors: [],
    items: [],
    environments: [],
    expandedId: null,
    detail: null,
    editing: null, // null = new, object = edit
    autoRefreshMs: 5000,
    timer: null,
  };

  async function apiFetch(path, opts = {}) {
    const headers = new Headers(opts.headers || {});
    headers.set("X-Ponto-Token", TOKEN);
    if (opts.body && !headers.has("Content-Type")) headers.set("Content-Type", "application/json");
    const res = await fetch(path, { ...opts, headers });
    if (res.status === 403) throw new Error("Token inválido. Recarregue a página.");
    return res;
  }

  async function apiJson(path, opts = {}) {
    const res = await apiFetch(path, opts);
    const data = await res.json().catch(() => ({}));
    if (!res.ok) throw new Error(data.error || "Erro na requisição.");
    return data;
  }

  // —— Tempo ——
  function fmtAgo(ts) {
    if (!ts) return "—";
    const diff = Date.now() - ts;
    if (diff < 0) return "agora";
    const s = Math.floor(diff / 1000);
    if (s < 60) return s + "s";
    const m = Math.floor(s / 60);
    if (m < 60) return m + "min";
    const h = Math.floor(m / 60);
    if (h < 24) return h + "h";
    return Math.floor(h / 24) + "d";
  }
  function fmtIn(ts) {
    if (!ts) return "—";
    const diff = ts - Date.now();
    if (diff <= 0) return "agora";
    const s = Math.floor(diff / 1000);
    if (s < 60) return "em " + s + "s";
    const m = Math.floor(s / 60);
    if (m < 60) return "em " + m + "min";
    const h = Math.floor(m / 60);
    return "em " + h + "h";
  }
  function fmtTs(ts) {
    if (!ts) return "—";
    return new Date(ts).toLocaleString("pt-BR", { hour12: false });
  }
  function fmtMs(ms) {
    if (ms == null) return "—";
    if (ms < 1000) return ms + "ms";
    return (ms / 1000).toFixed(2) + "s";
  }
  function esc(s) {
    return String(s == null ? "" : s).replace(/[&<>"']/g, (c) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" }[c]));
  }

  // —— Dados ——
  async function loadCollection() {
    try {
      const data = await apiJson("/api/collection");
      state.items = (data.items || []).map((it) => ({ id: it.id, name: it.name || it.url || it.id, url: it.url || "", method: it.method || "GET" }));
      state.environments = (data.environments || []).map((e) => ({ id: e.id, name: e.name || e.id }));
    } catch {
      state.items = [];
      state.environments = [];
    }
  }

  async function refresh() {
    try {
      const data = await apiJson("/api/monitors");
      state.monitors = data.monitors || [];
    } catch (e) {
      // keep previous list
    }
    renderSummary();
    renderList();
    if (state.expandedId) renderDetail(state.expandedId);
  }

  // —— Summary ——
  function renderSummary() {
    const list = state.monitors;
    const healthy = list.filter((m) => m.state === "HEALTHY").length;
    const notOk = list.filter((m) => m.state === "DOWN" || m.state === "DEGRADED").length;
    const paused = list.filter((m) => m.state === "PAUSED").length;
    const withAvail = list.filter((m) => m.availability24h != null);
    const avgAvail = withAvail.length ? withAvail.reduce((a, m) => a + m.availability24h, 0) / withAvail.length : null;
    const cards = [
      { label: "Total", value: String(list.length), cls: "blue" },
      { label: "Saudáveis", value: String(healthy), cls: "green" },
      { label: "Degradado/Down", value: String(notOk), cls: notOk ? "red" : "gray" },
      { label: "Pausados", value: String(paused), cls: "gray" },
      { label: "Disponib. média 24h", value: avgAvail == null ? "—" : avgAvail.toFixed(1) + "%", cls: "amber" },
    ];
    $("monitors-summary").innerHTML = cards.map((c) => `
      <div class="mon-card ${c.cls}">
        <div class="mon-card-label">${esc(c.label)}</div>
        <div class="mon-card-value">${esc(c.value)}</div>
      </div>`).join("");
  }

  // —— Lista ——
  function renderList() {
    const list = $("monitors-list");
    if (!state.monitors.length) {
      list.innerHTML = `<div class="mon-empty">Nenhum monitor configurado.<br/><button type="button" class="btn primary" id="btn-empty-new">+ Novo monitor</button></div>`;
      const b = $("btn-empty-new");
      if (b) b.addEventListener("click", () => openForm(null));
      return;
    }
    list.innerHTML = state.monitors.map((m) => {
      const itemName = (state.items.find((i) => i.id === m.itemId) || {}).name || m.itemId || "?";
      const itemUrl = (state.items.find((i) => i.id === m.itemId) || {}).url || "";
      const paused = m.state === "PAUSED";
      const running = !!m.running;
      return `
      <div class="mon-row ${state.expandedId === m.id ? "expanded" : ""}" data-id="${esc(m.id)}">
        <span class="mon-state-dot ${esc(m.state)}" title="${esc(m.state)}"></span>
        <div class="mon-main">
          <div class="mon-title">
            <h3>${esc(m.name)}</h3>
            <span class="mon-pill ${esc(m.state)}">${esc(m.state)}</span>
            ${running ? '<span class="mon-pill running">rodando…</span>' : ""}
          </div>
          <div class="mon-meta">
            <span><b>Requisição:</b> ${esc(itemName)}</span>
            ${itemUrl ? `<span class="muted">${esc(itemUrl)}</span>` : ""}
            <span><b>Intervalo:</b> ${m.intervalSeconds}s</span>
            <span><b>Última execução:</b> ${fmtAgo(m.lastRunAt)}</span>
            <span><b>Próxima:</b> ${paused ? "pausado" : fmtIn(m.nextRunAt)}</span>
          </div>
        </div>
        <div class="mon-stats">
          <div class="mon-stat"><div class="v">${m.availability24h == null ? "—" : m.availability24h.toFixed(1) + "%"}</div><div class="l">24h</div></div>
          <div class="mon-stat"><div class="v">${m.avgLatency24h == null ? "—" : fmtMs(m.avgLatency24h)}</div><div class="l">média</div></div>
          <div class="mon-stat"><div class="v">${m.p95Latency24h == null ? "—" : fmtMs(m.p95Latency24h)}</div><div class="l">P95</div></div>
          <div class="mon-stat"><div class="v">${m.consecutiveFailures || 0}</div><div class="l">falhas</div></div>
        </div>
        <div class="mon-actions">
          <button type="button" class="btn ghost sm" data-action="run" data-id="${esc(m.id)}" title="Executar agora">▶</button>
          <button type="button" class="btn ghost sm" data-action="pause" data-id="${esc(m.id)}" title="${paused ? "Retomar" : "Pausar"}">${paused ? "▶" : "⏸"}</button>
          <button type="button" class="btn ghost sm" data-action="edit" data-id="${esc(m.id)}" title="Editar">✎</button>
          <button type="button" class="btn ghost sm" data-action="delete" data-id="${esc(m.id)}" title="Excluir">🗑</button>
        </div>
        <div class="mon-detail" id="mon-detail-${esc(m.id)}"></div>
      </div>`;
    }).join("");

    list.querySelectorAll(".mon-row").forEach((row) => {
      row.addEventListener("click", (e) => {
        if (e.target.closest(".mon-actions")) return;
        toggleDetail(row.dataset.id);
      });
    });
    list.querySelectorAll("[data-action]").forEach((btn) => {
      btn.addEventListener("click", (e) => {
        e.stopPropagation();
        const id = btn.dataset.id;
        const action = btn.dataset.action;
        if (action === "run") runNow(id);
        else if (action === "pause") togglePause(id);
        else if (action === "edit") openForm(state.monitors.find((m) => m.id === id));
        else if (action === "delete") deleteMonitor(id);
      });
    });
  }

  // —— Detalhe ——
  async function toggleDetail(id) {
    if (state.expandedId === id) {
      state.expandedId = null;
      state.detail = null;
      renderList();
      return;
    }
    state.expandedId = id;
    renderList();
    await renderDetail(id);
  }

  async function renderDetail(id) {
    const box = $("mon-detail-" + id);
    if (!box) return;
    box.innerHTML = `<p class="muted">Carregando…</p>`;
    let data;
    try {
      data = await apiJson(`/api/monitors/${encodeURIComponent(id)}/history?limit=60`);
    } catch (e) {
      box.innerHTML = `<p class="err">${esc(e.message || "Erro ao carregar detalhes.")}</p>`;
      return;
    }
    if (state.expandedId !== id) return;
    state.detail = data;
    const runs = data.runs || []; // reversed (most recent first)
    const incidents = data.incidents || [];
    const history = (data.history || []).slice(-25).slice().reverse(); // newest first
    const chartRuns = runs.slice().reverse(); // oldest → newest

    box.innerHTML = `
      <div class="mon-detail-grid">
        <div class="mon-chart-box">
          <h4>Latência — últimas ${chartRuns.length} execuções</h4>
          ${svgChart(chartRuns)}
        </div>
        <div class="mon-side">
          <h4>Incidentes (recente primeiro)</h4>
          <div class="mon-incidents">
            ${incidents.length ? incidents.map((i) => `
              <div class="mon-incident">
                <span class="when">${esc(fmtTs(i.startTs))}</span>
                <span class="msg">${i.count} falha(s) · status ${esc(i.lastStatus || "?")}${i.lastError ? " · " + esc(i.lastError) : ""}</span>
              </div>`).join("") : '<p class="muted">Sem incidentes.</p>'}
          </div>
        </div>
      </div>
      <div class="mon-history">
        <table>
          <thead><tr><th>Quando</th><th>Status</th><th>Resposta</th><th>Validação</th><th>Erro</th></tr></thead>
          <tbody>
            ${history.map((r) => `
              <tr class="${r.ok ? "ok-row" : "bad-row"}">
                <td class="muted">${esc(fmtTs(r.ts))}</td>
                <td><span class="mon-badge ${r.ok ? "ok" : "bad"}">${esc(r.status)}</span></td>
                <td>${r.elapsedMs == null ? "—" : fmtMs(r.elapsedMs)}</td>
                <td>${r.validationOk == null ? "—" : (r.validationOk ? "ok" : "falhou")}</td>
                <td class="muted">${r.error ? esc(r.error) : ""}</td>
              </tr>`).join("") || '<tr><td colspan="5" class="muted">Sem histórico ainda.</td></tr>'}
          </tbody>
        </table>
      </div>`;
  }

  function svgChart(runs) {
    if (!runs.length) return '<div class="mon-chart-empty">Sem dados ainda.</div>';
    const w = 600, h = 110, pad = 6;
    const lat = runs.map((r) => r.elapsedMs || 0);
    const max = Math.max(...lat, 1);
    const min = Math.min(...lat, 0);
    const range = Math.max(max - min, 1);
    const n = runs.length;
    const x = (i) => pad + (n === 1 ? (w - 2 * pad) / 2 : (i / (n - 1)) * (w - 2 * pad));
    const y = (v) => h - pad - ((v - min) / range) * (h - 2 * pad);
    const pts = runs.map((r, i) => `${x(i).toFixed(1)},${y(r.elapsedMs || 0).toFixed(1)}`).join(" ");
    const circles = runs.map((r, i) => `<circle cx="${x(i).toFixed(1)}" cy="${y(r.elapsedMs || 0).toFixed(1)}" r="2.6" fill="${r.ok ? "#28a745" : "#e03131"}"><title>${esc(fmtTs(r.ts))} · ${esc(r.status)} · ${fmtMs(r.elapsedMs)}</title></circle>`).join("");
    const avg = lat.reduce((a, b) => a + b, 0) / lat.length;
    return `
      <svg viewBox="0 0 ${w} ${h}" preserveAspectRatio="none" role="img" aria-label="Gráfico de latência">
        <polyline points="${pts}" fill="none" stroke="#4c7ef0" stroke-width="2" stroke-linejoin="round" stroke-linecap="round"/>
        <line x1="${pad}" x2="${w - pad}" y1="${y(avg).toFixed(1)}" y2="${y(avg).toFixed(1)}" stroke="#b25e09" stroke-width="1" stroke-dasharray="5 4"/>
        ${circles}
      </svg>
      <p class="muted tiny">Média <b>${fmtMs(Math.round(avg))}</b> · mín ${fmtMs(Math.round(min))} · máx ${fmtMs(Math.round(max))} (pontos verdes = ok, vermelhos = falha)</p>`;
  }

  // —— Ações ——
  async function runNow(id) {
    try {
      await apiJson(`/api/monitors/${encodeURIComponent(id)}/run`, { method: "POST" });
    } catch (e) {
      alert(e.message || "Falha ao executar.");
    }
    refresh();
  }

  async function togglePause(id) {
    const m = state.monitors.find((x) => x.id === id);
    const paused = m && m.state === "PAUSED";
    try {
      await apiJson(`/api/monitors/${encodeURIComponent(id)}/${paused ? "resume" : "pause"}`, { method: "POST" });
    } catch (e) {
      alert(e.message || "Falha ao alterar estado.");
    }
    refresh();
  }

  async function deleteMonitor(id) {
    const m = state.monitors.find((x) => x.id === id);
    if (!confirm(`Excluir o monitor "${m ? m.name : id}"? O histórico será removido.`)) return;
    try {
      await apiJson(`/api/monitors/${encodeURIComponent(id)}`, { method: "DELETE" });
    } catch (e) {
      alert(e.message || "Falha ao excluir.");
    }
    if (state.expandedId === id) { state.expandedId = null; state.detail = null; }
    refresh();
  }

  // —— Formulário ——
  function openForm(mon) {
    state.editing = mon || null;
    $("monitor-form-title").textContent = mon ? "Editar monitor" : "Novo monitor";
    $("mon-name").value = mon ? mon.name : "";
    $("mon-interval").value = mon ? mon.intervalSeconds : 60;
    $("mon-timeout").value = mon ? mon.timeoutSeconds : 30;
    $("mon-status").value = mon ? mon.expectedStatus : 200;
    $("mon-max-ms").value = mon ? mon.maxResponseMs : 0;
    $("mon-threshold").value = mon ? mon.failureThreshold : 2;
    $("mon-validation").checked = mon ? mon.validationEnabled : false;
    $("mon-json-path").value = mon ? mon.jsonPath : "";
    $("mon-json-equals").value = mon ? mon.jsonEquals : "";
    toggleJsonFields();

    const itemSel = $("mon-item");
    itemSel.innerHTML = state.items.length
      ? state.items.map((i) => `<option value="${esc(i.id)}">${esc(i.method)} ${esc(i.name)}${i.url ? " — " + esc(i.url) : ""}</option>`).join("")
      : '<option value="">(sem requisições na collection)</option>';
    itemSel.value = mon ? mon.itemId : (state.items[0] ? state.items[0].id : "");

    const envSel = $("mon-env");
    envSel.innerHTML = '<option value="">(ambiente padrão)</option>' + state.environments.map((e) => `<option value="${esc(e.id)}">${esc(e.name)}</option>`).join("");
    envSel.value = mon ? (mon.environmentId || "") : "";

    $("mon-form-error").classList.add("hidden");
    $("monitor-form-dialog").showModal();
  }

  function toggleJsonFields() {
    $("mon-json-fields").classList.toggle("hidden", !$("mon-validation").checked);
  }

  async function saveForm(e) {
    e.preventDefault();
    const err = $("mon-form-error");
    err.classList.add("hidden");
    const body = {
      name: $("mon-name").value.trim(),
      itemId: $("mon-item").value,
      environmentId: $("mon-env").value || null,
      intervalSeconds: Number($("mon-interval").value),
      timeoutSeconds: Number($("mon-timeout").value),
      expectedStatus: Number($("mon-status").value),
      maxResponseMs: Number($("mon-max-ms").value) || 0,
      failureThreshold: Number($("mon-threshold").value) || 2,
      validationEnabled: $("mon-validation").checked,
      jsonPath: $("mon-json-path").value.trim(),
      jsonEquals: $("mon-json-equals").value.trim(),
    };
    if (!body.name) { showFormError("Informe o nome do monitor."); return; }
    if (!body.itemId) { showFormError("Selecione uma requisição da collection."); return; }
    try {
      if (state.editing) {
        await apiJson(`/api/monitors/${encodeURIComponent(state.editing.id)}`, { method: "PUT", body: JSON.stringify(body) });
      } else {
        await apiJson("/api/monitors", { method: "POST", body: JSON.stringify(body) });
      }
      $("monitor-form-dialog").close();
      refresh();
    } catch (e2) {
      showFormError(e2.message || "Falha ao salvar.");
    }
  }

  function showFormError(msg) {
    const err = $("mon-form-error");
    err.textContent = msg;
    err.classList.remove("hidden");
  }

  // —— Settings ——
  function openSettings() {
    apiJson("/api/monitors/settings").then((s) => {
      $("mon-set-max-concurrent").value = s.maxConcurrent || 3;
      $("mon-set-history-limit").value = s.historyLimit || 500;
      $("monitor-settings-dialog").showModal();
    }).catch((e) => alert(e.message || "Falha ao carregar configurações."));
  }

  async function saveSettings(e) {
    e.preventDefault();
    try {
      await apiJson("/api/monitors/settings", {
        method: "PUT",
        body: JSON.stringify({
          maxConcurrent: Number($("mon-set-max-concurrent").value),
          historyLimit: Number($("mon-set-history-limit").value),
        }),
      });
      $("monitor-settings-dialog").close();
      refresh();
    } catch (e2) {
      alert(e2.message || "Falha ao salvar configurações.");
    }
  }

  // —— View ——
  function openView() {
    $("monitors-view").classList.remove("hidden");
    loadCollection().then(refresh);
    if (!state.timer) state.timer = setInterval(refresh, state.autoRefreshMs);
  }

  function closeView() {
    $("monitors-view").classList.add("hidden");
    state.expandedId = null;
    state.detail = null;
    if (state.timer) { clearInterval(state.timer); state.timer = null; }
  }

  // —— Wiring ——
  document.addEventListener("DOMContentLoaded", () => {
    $("btn-monitors").addEventListener("click", openView);
    $("btn-monitors-close").addEventListener("click", closeView);
    $("btn-monitor-refresh").addEventListener("click", refresh);
    $("btn-monitor-settings").addEventListener("click", openSettings);
    $("btn-monitor-new").addEventListener("click", () => openForm(null));
    $("monitor-form").addEventListener("submit", saveForm);
    $("btn-mon-cancel").addEventListener("click", () => $("monitor-form-dialog").close());
    $("mon-validation").addEventListener("change", toggleJsonFields);
    $("monitor-settings-form").addEventListener("submit", saveSettings);
    $("btn-mon-settings-close").addEventListener("click", () => $("monitor-settings-dialog").close());
    document.addEventListener("keydown", (e) => {
      if (e.key === "Escape" && !$("monitors-view").classList.contains("hidden") && !e.target.closest("dialog")) {
        closeView();
      }
    });
  });
})();
