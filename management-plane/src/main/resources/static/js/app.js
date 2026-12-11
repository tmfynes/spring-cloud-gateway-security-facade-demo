(function () {
  "use strict";

  const TOKEN_KEY = "mgmt-admin-token";
  let refreshTimer = null;
  let actionInFlight = false;

  function getToken() {
    const url = new URL(window.location.href);
    const qpToken = url.searchParams.get("token");
    if (qpToken) {
      sessionStorage.setItem(TOKEN_KEY, qpToken);
      url.searchParams.delete("token");
      window.history.replaceState({}, "", url.toString());
    }
    return sessionStorage.getItem(TOKEN_KEY);
  }

  function setToken(token) {
    sessionStorage.setItem(TOKEN_KEY, token);
  }

  function clearToken() {
    sessionStorage.removeItem(TOKEN_KEY);
    window.location.reload();
  }

  async function api(path, options) {
    const token = getToken();
    const opts = options || {};
    opts.headers = Object.assign({}, opts.headers, {
      "X-Admin-Token": token || "",
      "Content-Type": "application/json"
    });
    const response = await fetch(path, opts);
    if (response.status === 401) {
      showGate("Unauthorized — check the admin token.");
      throw new Error("unauthorized");
    }
    if (!response.ok) {
      throw new Error("request failed: " + response.status);
    }
    const text = await response.text();
    return text ? JSON.parse(text) : null;
  }

  function showGate(message) {
    document.getElementById("app").hidden = true;
    document.getElementById("tokenGate").style.display = "flex";
    document.getElementById("tokenError").textContent = message || "";
  }

  function hideGate() {
    document.getElementById("tokenGate").style.display = "none";
    document.getElementById("app").hidden = false;
  }

  function fillCard(cardId, fields) {
    const card = document.getElementById(cardId);
    Object.entries(fields).forEach(([key, value]) => {
      const el = card.querySelector('[data-field="' + key + '"]');
      if (!el) return;
      if (key === "state") {
        el.textContent = value;
        el.className = "pill " + (value === "STARTED" ? "up" : "down");
      } else if (key === "health") {
        el.textContent = value;
        el.className = value === "UP" ? "up" : "down";
      } else if (key === "blockedStrings") {
        el.innerHTML = "";
        (value || []).forEach((s) => {
          const chip = document.createElement("span");
          chip.className = "chip";
          chip.textContent = s;
          el.appendChild(chip);
        });
      } else if (Array.isArray(value)) {
        el.textContent = value.length ? value.join(", ") : "(none)";
      } else {
        el.textContent = value == null ? "-" : String(value);
      }
    });
  }

  async function refreshStatus() {
    if (actionInFlight) return;
    const dash = await api("/api/status");
    document.getElementById("modeBadge").textContent = dash.mode;

    fillCard("echoCard", {
      state: dash.echoServer.state,
      protection: dash.echoServer.protection,
      publicRoutes: dash.echoServer.publicRoutes,
      internalRoutes: dash.echoServer.internalRoutes
    });

    fillCard("gatewayCard", {
      state: dash.gateway.state,
      health: dash.gateway.health,
      publicRoutes: dash.gateway.publicRoutes,
      backendUri: dash.gateway.backendUri,
      pathStrip: dash.gateway.path + " / strip " + dash.gateway.stripPrefix,
      blockedStrings: dash.gateway.blockedStrings
    });

    document.getElementById("policies").textContent = (dash.policies || [])
      .map((p) => p.source + " -> " + p.destination + " " + p.protocol + "/" + p.port + (p.present ? "" : " (missing)"))
      .join(", ") || "(none)";

    document.getElementById("cutover").textContent = dash.cutover.active
      ? "ACTIVE — public on " + dash.cutover.publicOn
      : "inactive — public on " + dash.cutover.publicOn;
  }

  async function refreshApps() {
    const apps = await api("/api/apps");
    const select = document.getElementById("targetApp");
    select.innerHTML = "";
    apps.forEach((a) => {
      const opt = document.createElement("option");
      opt.value = a.name;
      opt.textContent = a.name + " (" + a.state + ")";
      select.appendChild(opt);
    });
    if (apps.some((a) => a.name === "echo-server")) select.value = "echo-server";
  }

  async function refreshEvents() {
    const events = await api("/api/events");
    const list = document.getElementById("eventList");
    list.innerHTML = "";
    events.forEach((e) => {
      const li = document.createElement("li");
      li.className = e.ok ? "ok" : "failed";
      li.textContent = "[" + e.ts + "] " + e.action + ": " + e.summary + (e.error ? " (" + e.error + ")" : "");
      list.appendChild(li);
    });
  }

  async function refreshAll() {
    try {
      await Promise.all([refreshStatus(), refreshEvents()]);
    } catch (e) {
      // handled via showGate on 401; otherwise surface nothing further on a background poll
    }
  }

  async function withAction(fn) {
    actionInFlight = true;
    try {
      await fn();
      await refreshAll();
    } finally {
      actionInFlight = false;
    }
  }

  function wireForms() {
    document.getElementById("injectForm").addEventListener("submit", async (ev) => {
      ev.preventDefault();
      const targetApp = document.getElementById("targetApp").value;
      const gatewayApp = document.getElementById("gatewayApp").value;
      const catchAll = document.getElementById("catchAll").checked;
      const blockedRaw = document.getElementById("blockedStrings").value.trim();

      await withAction(async () => {
        if (blockedRaw) {
          const blockedStrings = blockedRaw.split(",").map((s) => s.trim()).filter(Boolean);
          await api("/api/rules", { method: "POST", body: JSON.stringify({ gatewayApp, blockedStrings }) });
        }
        await api("/api/inject", { method: "POST", body: JSON.stringify({ targetApp, gatewayApp, catchAll }) });
      });
    });

    document.getElementById("cutoverBtn").addEventListener("click", async () => {
      const targetApp = document.getElementById("targetApp").value;
      const gatewayApp = document.getElementById("gatewayApp").value;
      if (!window.confirm("Move " + targetApp + "'s public hostname onto " + gatewayApp + "?")) return;
      await withAction(() => api("/api/cutover", { method: "POST", body: JSON.stringify({ targetApp, gatewayApp }) }));
    });

    document.getElementById("bypassBtn").addEventListener("click", async () => {
      const targetApp = document.getElementById("targetApp").value;
      const gatewayApp = document.getElementById("gatewayApp").value;
      await withAction(() => api("/api/bypass", { method: "POST", body: JSON.stringify({ targetApp, gatewayApp }) }));
    });

    document.getElementById("logoutBtn").addEventListener("click", clearToken);

    document.getElementById("tokenSubmit").addEventListener("click", async () => {
      const value = document.getElementById("tokenInput").value.trim();
      if (!value) return;
      setToken(value);
      await start();
    });
  }

  async function start() {
    try {
      await refreshAll();
      await refreshApps();
      hideGate();
      if (refreshTimer) clearInterval(refreshTimer);
      refreshTimer = setInterval(refreshAll, 5000);
    } catch (e) {
      showGate(getToken() ? "Unauthorized — check the admin token." : "");
    }
  }

  document.addEventListener("DOMContentLoaded", () => {
    wireForms();
    if (getToken()) {
      start();
    } else {
      showGate("");
    }
  });
})();
