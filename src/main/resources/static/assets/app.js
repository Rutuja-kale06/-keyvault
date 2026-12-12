/* ==========================================================================
   KeyVault console
   Plain ES modules. No framework, no build step.
   ========================================================================== */

const API = {
  me: "/api/auth/me",
  login: "/api/auth/login",
  logout: "/api/auth/logout",
  overview: (days) => `/api/admin/overview?days=${days}`,
  requests: "/api/admin/requests",
  employees: "/api/admin/employees",
  departments: "/api/admin/departments",
  tokens: "/api/admin/tokens",
  providers: "/api/admin/providers",
  models: "/api/admin/models",
  audit: "/api/admin/audit",
  auditVerify: "/api/admin/audit/verify",
  alerts: "/api/admin/alerts",
  anomalyScan: "/api/admin/anomalies/scan",
  myTokens: "/api/me/tokens",
};

const state = {
  user: null,
  days: 14,
  requestPage: 0,
  requestSize: 15,
  requestFilters: { q: "", decision: "", model: "" },
  auditPage: 0,
  requestCache: new Map(),
  models: null,
  employees: null,
  departments: null,
};

/* ------------------------------------------------------------- utilities -- */

const $ = (selector, root = document) => root.querySelector(selector);
const $$ = (selector, root = document) => Array.from(root.querySelectorAll(selector));

function esc(value) {
  return String(value ?? "").replace(/[&<>"']/g, (c) => ({
    "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;",
  }[c]));
}

const numberFmt = new Intl.NumberFormat("en-US");

function num(value) {
  return numberFmt.format(Number(value || 0));
}

function money(value, digits) {
  const v = Number(value || 0);
  if (digits !== undefined) return "$" + v.toFixed(digits);
  if (v !== 0 && Math.abs(v) < 0.01) return "$" + v.toFixed(4);
  return "$" + v.toFixed(2);
}

function compact(value) {
  const v = Number(value || 0);
  if (Math.abs(v) >= 1_000_000) return (v / 1_000_000).toFixed(1) + "M";
  if (Math.abs(v) >= 1_000) return (v / 1_000).toFixed(v >= 10_000 ? 0 : 1) + "k";
  return String(v);
}

function relTime(iso) {
  if (!iso) return "—";
  const then = new Date(iso).getTime();
  if (Number.isNaN(then)) return "—";
  const diff = Date.now() - then;
  if (diff < 45_000) return "just now";
  if (diff < 3_600_000) return Math.round(diff / 60_000) + "m ago";
  if (diff < 86_400_000) return Math.round(diff / 3_600_000) + "h ago";
  if (diff < 7 * 86_400_000) return Math.round(diff / 86_400_000) + "d ago";
  return new Date(iso).toLocaleDateString(undefined, { month: "short", day: "numeric" });
}

function fmtDate(iso) {
  if (!iso) return "—";
  return new Date(iso).toLocaleDateString(undefined, { month: "short", day: "numeric", year: "numeric" });
}

function fmtDateTime(iso) {
  if (!iso) return "—";
  return new Date(iso).toLocaleString(undefined, {
    month: "short", day: "numeric", hour: "2-digit", minute: "2-digit",
  });
}

function initials(name) {
  const parts = String(name || "?").trim().split(/\s+/).slice(0, 2);
  return parts.map((p) => p[0] || "").join("").toUpperCase() || "?";
}

function avatarStyle(name) {
  let hash = 0;
  for (const ch of String(name || "")) hash = (hash * 31 + ch.charCodeAt(0)) % 360;
  return `background:hsl(${hash} 18% 20%);color:hsl(${hash} 42% 72%);border-color:hsl(${hash} 18% 28%)`;
}

function avatar(name, small) {
  return `<span class="avatar"${small ? ' style="width:26px;height:26px;font-size:9.5px;border-radius:7px;' + avatarStyle(name) + '"' : ' style="' + avatarStyle(name) + '"'}>${esc(initials(name))}</span>`;
}

function pill(status) {
  const key = String(status || "").toLowerCase().replace(/\s+/g, "_");
  return `<span class="pill pill-${esc(key)}">${esc(String(status || "").replace(/_/g, " "))}</span>`;
}

const ICONS = {
  overview: '<rect x="3" y="3" width="7" height="7" rx="1.5"/><rect x="14" y="3" width="7" height="7" rx="1.5"/><rect x="3" y="14" width="7" height="7" rx="1.5"/><rect x="14" y="14" width="7" height="7" rx="1.5"/>',
  activity: '<path d="M3 12h4l2.5-7 4 14 2.5-7h5"/>',
  users: '<circle cx="9" cy="8" r="3"/><path d="M3.5 20a5.5 5.5 0 0 1 11 0"/><path d="M16 5.5a2.7 2.7 0 0 1 0 5.4"/><path d="M17.5 14.5a5 5 0 0 1 3 4.5"/>',
  key: '<circle cx="8" cy="8" r="4"/><path d="M11 11l9 9"/><path d="M17 17l2-2 2 2"/>',
  plug: '<path d="M9 3v6M15 3v6"/><path d="M6 9h12v3a6 6 0 0 1-12 0z"/><path d="M12 18v3"/>',
  cpu: '<rect x="6" y="6" width="12" height="12" rx="2"/><rect x="10" y="10" width="4" height="4"/><path d="M9 2v3M15 2v3M9 19v3M15 19v3M2 9h3M2 15h3M19 9h3M19 15h3"/>',
  shield: '<path d="M12 3l7 3v5c0 5-3 8-7 10-4-2-7-5-7-10V6z"/><path d="M9 12l2 2 4-4"/>',
  alert: '<path d="M12 3.5l9 16.5H3z"/><path d="M12 9.5v4.5"/><circle cx="12" cy="17" r=".6" fill="currentColor" stroke="none"/>',
  logout: '<path d="M10 4H5v16h5"/><path d="M14 8l4 4-4 4"/><path d="M8 12h10"/>',
  refresh: '<path d="M20 11a8 8 0 1 0-2.4 6.4"/><path d="M20 4v7h-7"/>',
  plus: '<path d="M12 5v14M5 12h14"/>',
  copy: '<rect x="9" y="9" width="11" height="11" rx="2"/><path d="M5 15V5a2 2 0 0 1 2-2h10"/>',
  check: '<path d="M4 12l5 5L20 6"/>',
  x: '<path d="M6 6l12 12M18 6L6 18"/>',
  search: '<circle cx="11" cy="11" r="6"/><path d="M16 16l4 4"/>',
  bolt: '<path d="M13 2L4 14h6l-1 8 9-12h-6z"/>',
  building: '<path d="M4 21V5a2 2 0 0 1 2-2h7a2 2 0 0 1 2 2v16"/><path d="M15 9h3a2 2 0 0 1 2 2v10"/><path d="M8 7h3M8 11h3M8 15h3M2 21h20"/>',
  arrow: '<path d="M5 12h14M13 6l6 6-6 6"/>',
  download: '<path d="M12 3v12M7 10l5 5 5-5"/><path d="M5 20h14"/>',
  clock: '<circle cx="12" cy="12" r="9"/><path d="M12 7v5l3 2"/>',
};

function icon(name, size = 15) {
  return `<svg viewBox="0 0 24 24" width="${size}" height="${size}" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">${ICONS[name] || ""}</svg>`;
}

/* ------------------------------------------------------------------ api --- */

class HttpError extends Error {
  constructor(message, status, payload) {
    super(message);
    this.status = status;
    this.payload = payload;
  }
}

async function api(path, options = {}) {
  const { method = "GET", body } = options;
  const response = await fetch(path, {
    method,
    credentials: "same-origin",
    headers: body !== undefined ? { "Content-Type": "application/json" } : {},
    body: body !== undefined ? JSON.stringify(body) : undefined,
  });
  const text = await response.text();
  let data = null;
  if (text) {
    try { data = JSON.parse(text); } catch { data = text; }
  }
  if (!response.ok) {
    if (response.status === 401 && !path.startsWith("/api/auth/login")) {
      state.user = null;
      renderLogin("Your session expired. Sign in again.");
    }
    const message = (data && data.message) || `Request failed (${response.status})`;
    throw new HttpError(message, response.status, data);
  }
  return data;
}

/* ----------------------------------------------------------------- ui ----- */

let toastTimer = null;

function toast(message, kind = "ok") {
  const root = $("#toast-root");
  const el = document.createElement("div");
  el.className = "toast" + (kind === "error" ? " error" : kind === "warn" ? " warn" : "");
  el.textContent = message;
  root.appendChild(el);
  setTimeout(() => el.remove(), 4200);
}

function closeModal() {
  $("#modal-root").innerHTML = "";
}

function openModal({ title, subtitle = "", body = "", submitText = "Save", cancelText = "Cancel", wide = false, readOnly = false, onSubmit }) {
  const root = $("#modal-root");
  root.innerHTML = `
    <div class="modal-backdrop" data-backdrop="1">
      <div class="modal ${wide ? "wide" : ""}" role="dialog" aria-modal="true" aria-label="${esc(title)}">
        <form id="modal-form" novalidate>
          <div class="modal-head">
            <div>
              <div class="modal-title">${esc(title)}</div>
              ${subtitle ? `<div class="modal-sub">${esc(subtitle)}</div>` : ""}
            </div>
            <button type="button" class="modal-x" data-close="1" aria-label="Close">${icon("x", 13)}</button>
          </div>
          <div class="modal-body">
            <div class="form-error" id="modal-error"></div>
            ${body}
          </div>
          <div class="modal-foot ${readOnly ? "between" : ""}">
            ${readOnly
              ? `<button type="button" class="btn" data-close="1">Close</button>`
              : `<button type="button" class="btn" data-close="1">${esc(cancelText)}</button>
                 <button type="submit" class="btn btn-primary" id="modal-submit">${esc(submitText)}</button>`}
          </div>
        </form>
      </div>
    </div>`;

  const backdrop = $(".modal-backdrop", root);
  const form = $("#modal-form", root);

  root.querySelectorAll("[data-close]").forEach((el) => el.addEventListener("click", closeModal));
  backdrop.addEventListener("mousedown", (event) => {
    if (event.target === backdrop) closeModal();
  });
  document.addEventListener("keydown", function onKey(event) {
    if (event.key === "Escape") {
      closeModal();
      document.removeEventListener("keydown", onKey);
    }
  });

  if (!readOnly && onSubmit) {
    form.addEventListener("submit", async (event) => {
      event.preventDefault();
      const submit = $("#modal-submit", root);
      const error = $("#modal-error", root);
      error.classList.remove("show");
      submit.disabled = true;
      const original = submit.textContent;
      submit.textContent = "Working...";
      try {
        const values = Object.fromEntries(new FormData(form).entries());
        await onSubmit(values, (message) => {
          error.textContent = message;
          error.classList.add("show");
        });
        closeModal();
      } catch (err) {
        error.textContent = err.message || "Something went wrong";
        error.classList.add("show");
      } finally {
        submit.disabled = false;
        submit.textContent = original;
      }
    });
    const first = form.querySelector("input, select, textarea");
    if (first) setTimeout(() => first.focus(), 60);
  }
}

function confirmModal({ title, message, confirmText = "Confirm", danger = false, reason = true, onSubmit }) {
  openModal({
    title,
    submitText: confirmText,
    body: `
      <p class="small" style="color:var(--text-dim);line-height:1.6;margin-bottom:14px">${esc(message)}</p>
      ${reason ? `<div class="field"><label for="confirm-reason">Reason <span class="hint">recorded in the audit trail</span></label>
        <input class="input" id="confirm-reason" name="reason" placeholder="Optional note" maxlength="240" /></div>` : ""}`,
    onSubmit: async (values, showError) => onSubmit(values.reason || "", showError),
  });
  if (danger) {
    const submit = $("#modal-submit");
    if (submit) submit.classList.add("btn-danger");
  }
}

function pageHead({ eyebrow = "Governance", title, sub, actions = "" }) {
  return `
    <section class="page-head">
      <div>
        <div class="eyebrow">${esc(eyebrow)}</div>
        <h1>${esc(title)}</h1>
        ${sub ? `<p class="sub">${esc(sub)}</p>` : ""}
      </div>
      <div class="head-actions">${actions}</div>
    </section>`;
}

function skeleton() {
  return `<div class="loading-block"><div class="skeleton"></div><div class="skeleton"></div><div class="skeleton"></div></div>`;
}

function errorCard(error) {
  return `<section class="card" style="text-align:center;padding:44px 24px">
    <div style="color:var(--danger);margin-bottom:10px">${icon("alert", 22)}</div>
    <div style="font-weight:600;margin-bottom:6px">Could not load this view</div>
    <p class="small dim" style="margin-bottom:16px">${esc(error.message || "Unexpected error")}</p>
    <button class="btn" onclick="location.reload()">Retry</button>
  </section>`;
}

function emptyState(message) {
  return `<div class="empty">${icon("activity", 22)}${esc(message)}</div>`;
}

function progressClass(pct) {
  if (pct >= 90) return "danger";
  if (pct >= 65) return "warn";
  return "";
}

function barWidth(pct) {
  const value = Number(pct || 0);
  return value > 0 ? Math.max(2, Math.min(100, value)) : 0;
}

/* ---------------------------------------------------------------- login --- */

function renderLogin(notice = "") {
  document.title = "Sign in - KeyVault";
  $("#app").innerHTML = `
  <div class="login-wrap">
    <section class="login-hero">
      <div class="login-brand">
        <span class="brand-mark"><span class="logo-glyph"></span></span>
        <div>
          <div class="brand-name">KEYVAULT</div>
          <div class="brand-sub">Enterprise API access gateway</div>
        </div>
      </div>
      <div class="login-hero-body">
        <h1>Your API keys never leave <em>the building.</em></h1>
        <p class="lede">KeyVault replaces shared provider keys with identity-bound virtual credentials.
          Every request is authorized, proxied and attributed to a real employee &mdash; then written
          to a tamper-evident audit trail.</p>
        <div class="login-points">
          <div class="login-point"><div class="n">01</div><div class="t">Opaque tokens, hashed at rest, revocable in one click</div></div>
          <div class="login-point"><div class="n">02</div><div class="t">Model scopes, rate limits, IP rules and monthly budgets</div></div>
          <div class="login-point"><div class="n">03</div><div class="t">Provider secrets injected server-side, never returned by the API</div></div>
          <div class="login-point"><div class="n">04</div><div class="t">Per-employee usage, cost attribution and anomaly alerts</div></div>
        </div>
      </div>
      <div class="login-foot">
        <span>SPRING BOOT 3</span><span>AES-256-GCM</span><span>HASH-CHAINED AUDIT</span><span>OPAQUE TOKENS</span>
      </div>
    </section>

    <section class="login-panel">
      <div class="login-card">
        <h2>Sign in to the console</h2>
        <p class="sub">Administrator credentials are required for the governance console.</p>
        <div class="form-error ${notice ? "show" : ""}" id="login-error">${esc(notice)}</div>
        <form id="login-form" novalidate>
          <div class="field">
            <label for="email">Work email</label>
            <input class="input" id="email" name="email" type="email" autocomplete="username" placeholder="you@company.com" required />
          </div>
          <div class="field">
            <label for="password">Password</label>
            <input class="input" id="password" name="password" type="password" autocomplete="current-password" placeholder="••••••••••••" required />
          </div>
          <button class="btn btn-primary" type="submit" id="login-submit">Authenticate</button>
        </form>
        <div class="demo-box">
          <div class="k">Demo environment</div>
          <div class="row"><span>Administrator</span><code>ops.admin@keyvault.io / Admin@12345</code></div>
          <div class="row"><span>Employee</span><code>prasad@keyvault.io / Employee@12345</code></div>
          <button class="btn btn-sm demo-fill" id="demo-fill" type="button">Fill administrator credentials</button>
        </div>
        <p class="small dim" style="margin-top:18px;line-height:1.6">Sessions use an HttpOnly, SameSite cookie.
          Virtual keys are never accepted as console credentials.</p>
      </div>
    </section>
  </div>`;

  $("#demo-fill").addEventListener("click", () => {
    $("#email").value = "ops.admin@keyvault.io";
    $("#password").value = "Admin@12345";
  });

  $("#login-form").addEventListener("submit", async (event) => {
    event.preventDefault();
    const error = $("#login-error");
    const button = $("#login-submit");
    error.classList.remove("show");
    button.disabled = true;
    button.textContent = "Authenticating...";
    try {
      const user = await api(API.login, {
        method: "POST",
        body: { email: $("#email").value.trim(), password: $("#password").value },
      });
      state.user = user;
      await enterConsole();
    } catch (err) {
      error.textContent = err.message;
      error.classList.add("show");
    } finally {
      button.disabled = false;
      button.textContent = "Authenticate";
    }
  });
}

/* ---------------------------------------------------------------- shell --- */

const ADMIN_NAV = [
  {
    label: "Oversight",
    items: [
      { route: "overview", label: "Overview", icon: "overview" },
      { route: "requests", label: "Request log", icon: "activity" },
      { route: "alerts", label: "Alerts", icon: "alert", badge: "alert-count" },
    ],
  },
  {
    label: "Governance",
    items: [
      { route: "employees", label: "Employees", icon: "users" },
      { route: "keys", label: "Virtual keys", icon: "key" },
      { route: "providers", label: "Providers", icon: "plug" },
      { route: "models", label: "Model catalog", icon: "cpu" },
    ],
  },
  {
    label: "Trust",
    items: [{ route: "audit", label: "Audit trail", icon: "shield" }],
  },
];

function navMarkup() {
  const admin = state.user.role === "ADMIN";
  const groups = admin
    ? ADMIN_NAV
    : [{ label: "Self service", items: [{ route: "my-access", label: "My access", icon: "key" }] }];
  return groups.map((group) => `
    <div class="nav-group">
      <div class="nav-label">${esc(group.label)}</div>
      ${group.items.map((item) => `
        <a class="nav-item" href="#/${item.route}" data-route="${item.route}">
          ${icon(item.icon)}
          <span>${esc(item.label)}</span>
          ${item.badge ? `<span class="count" id="${item.badge}" hidden></span>` : ""}
        </a>`).join("")}
    </div>`).join("");
}

function renderShell() {
  const admin = state.user.role === "ADMIN";
  document.title = "KeyVault console";
  $("#app").innerHTML = `
    <div class="app">
      <aside class="sidebar">
        <div class="brand">
          <span class="brand-mark"><span class="logo-glyph"></span></span>
          <div class="brand-text">
            <div class="brand-name">KEYVAULT</div>
            <div class="brand-sub">Access gateway</div>
          </div>
        </div>
        <div class="env-chip">
          <span class="env-dot"></span>Production
          <span class="mono">v0.1</span>
        </div>
        <nav class="nav">${navMarkup()}</nav>
        <div class="sidebar-foot">
          <div class="user-card">
            ${avatar(state.user.fullName)}
            <div class="user-meta">
              <div class="user-name">${esc(state.user.fullName)}</div>
              <div class="user-role">${esc(state.user.role)} · ${esc(state.user.department)}</div>
            </div>
            <button class="icon-btn" id="logout-btn" title="Sign out" aria-label="Sign out">${icon("logout", 14)}</button>
          </div>
        </div>
      </aside>
      <div class="main">
        <div class="utility-bar">
          <div class="crumbs"><strong>KeyVault</strong><span class="sep">/</span><span id="crumb">Overview</span></div>
          <div class="utility-spacer"></div>
          <div class="utility-note"><span class="pulse"></span>${admin ? "Gateway live" : "Identity verified"}</div>
          <button class="icon-btn" id="refresh-btn" title="Refresh view" aria-label="Refresh view">${icon("refresh", 14)}</button>
        </div>
        <main class="view" id="view"></main>
      </div>
    </div>`;

  $("#logout-btn").addEventListener("click", async () => {
    try { await api(API.logout, { method: "POST" }); } catch { /* ignore */ }
    state.user = null;
    renderLogin();
  });
  $("#refresh-btn").addEventListener("click", () => route(true));
  if (admin) loadAlertBadge();
}

function setActiveNav(routeName, crumb) {
  $$(".nav-item").forEach((el) => el.classList.toggle("active", el.dataset.route === routeName));
  const target = $(".nav-item.active");
  if (target && crumb) $("#crumb").textContent = crumb;
}

async function loadAlertBadge() {
  try {
    const alerts = await api(API.alerts);
    const open = alerts.filter((a) => a.status === "OPEN").length;
    const badge = $("#alert-count");
    if (badge) {
      badge.hidden = open === 0;
      badge.textContent = String(open);
    }
  } catch { /* non critical */ }
}

/* -------------------------------------------------------------- routing --- */

const ROUTES = {
  overview: { render: renderOverview, crumb: "Overview" },
  requests: { render: renderRequests, crumb: "Request log" },
  employees: { render: renderEmployees, crumb: "Employees" },
  keys: { render: renderKeys, crumb: "Virtual keys" },
  providers: { render: renderProviders, crumb: "Providers" },
  models: { render: renderModels, crumb: "Model catalog" },
  audit: { render: renderAudit, crumb: "Audit trail" },
  alerts: { render: renderAlerts, crumb: "Alerts" },
  "my-access": { render: renderMyAccess, crumb: "My access" },
};

function currentRoute() {
  return (location.hash.replace(/^#\/?/, "") || "").split("?")[0];
}

async function route(force = false) {
  if (!state.user) return;
  const admin = state.user.role === "ADMIN";
  let name = currentRoute();
  if (admin) {
    if (!ROUTES[name] || name === "my-access") name = "overview";
  } else if (name !== "my-access") {
    name = "my-access";
  }
  if (currentRoute() !== name) {
    history.replaceState(null, "", `#/${name}`);
  }
  setActiveNav(name, ROUTES[name].crumb);
  const view = $("#view");
  if (force) view.innerHTML = skeleton();
  else view.innerHTML = skeleton();
  try {
    await ROUTES[name].render(view);
  } catch (error) {
    if (error.status === 401) return;
    view.innerHTML = errorCard(error);
  }
}

window.addEventListener("hashchange", () => route());

async function enterConsole() {
  renderShell();
  const admin = state.user.role === "ADMIN";
  if (!location.hash || location.hash === "#/" || location.hash === "#") {
    location.hash = admin ? "#/overview" : "#/my-access";
  }
  await route(true);
}

/* ------------------------------------------------------------- overview --- */

function niceTop(max, ticks = 4) {
  if (max <= 0) return 1;
  const rough = max / ticks;
  const power = Math.pow(10, Math.floor(Math.log10(rough)));
  const step = [1, 2, 2.5, 5, 10].find((m) => m * power >= rough) * power;
  return Math.max(step, 1) * ticks;
}

function chartSvg(series) {
  const width = 780;
  const height = 236;
  const pad = { l: 42, r: 12, t: 16, b: 28 };
  const innerW = width - pad.l - pad.r;
  const innerH = height - pad.t - pad.b;
  const points = series.length ? series : [{ date: "", requests: 0, denied: 0 }];
  const maxValue = Math.max(1, ...points.map((p) => Math.max(p.requests, p.denied)));
  const top = niceTop(maxValue);
  const xAt = (i) => pad.l + (points.length <= 1 ? innerW / 2 : (i * innerW) / (points.length - 1));
  const yAt = (v) => pad.t + innerH - (v / top) * innerH;
  const line = (key) => points.map((p, i) => `${i === 0 ? "M" : "L"}${xAt(i).toFixed(2)},${yAt(p[key]).toFixed(2)}`).join(" ");
  const area = `${line("requests")} L${xAt(points.length - 1).toFixed(2)},${(pad.t + innerH).toFixed(2)} L${pad.l},${(pad.t + innerH).toFixed(2)} Z`;
  const grid = [0, 0.25, 0.5, 0.75, 1].map((f) => {
    const y = pad.t + innerH * (1 - f);
    return `<line class="grid-line" x1="${pad.l}" y1="${y}" x2="${width - pad.r}" y2="${y}"/>
            <text x="${pad.l - 8}" y="${y + 3}" text-anchor="end">${compact(top * f)}</text>`;
  }).join("");
  const labelEvery = Math.ceil(points.length / 7);
  const xLabels = points.map((p, i) => {
    if (i % labelEvery !== 0 && i !== points.length - 1) return "";
    const label = new Date(p.date + "T00:00:00Z").toLocaleDateString(undefined, { month: "short", day: "numeric" });
    return `<text x="${xAt(i)}" y="${height - 8}" text-anchor="middle">${esc(label)}</text>`;
  }).join("");
  return `
    <svg class="chart" viewBox="0 0 ${width} ${height}" role="img" aria-label="Requests per day">
      <defs>
        <linearGradient id="kv-area" x1="0" y1="0" x2="0" y2="1">
          <stop offset="0%" stop-color="#b6f36b" stop-opacity="0.28"/>
          <stop offset="100%" stop-color="#b6f36b" stop-opacity="0"/>
        </linearGradient>
      </defs>
      ${grid}
      <line class="axis-line" x1="${pad.l}" y1="${pad.t + innerH}" x2="${width - pad.r}" y2="${pad.t + innerH}"/>
      <path d="${area}" fill="url(#kv-area)"/>
      <path d="${line("denied")}" fill="none" stroke="#ff7262" stroke-width="1.4" stroke-dasharray="3 4" opacity="0.8"/>
      <path d="${line("requests")}" fill="none" stroke="#b6f36b" stroke-width="1.9" stroke-linecap="round" stroke-linejoin="round"/>
      ${points.map((p, i) => `<circle cx="${xAt(i).toFixed(2)}" cy="${yAt(p.requests).toFixed(2)}" r="2" fill="#b6f36b" opacity="0"><title>${esc(p.date)}: ${num(p.requests)} requests, ${num(p.denied)} denied</title></circle>`).join("")}
      ${xLabels}
    </svg>`;
}

async function renderOverview(view) {
  const data = await api(API.overview(state.days));
  const k = data.kpis;
  const deltaClass = k.requestsDeltaPct > 0 ? "up" : k.requestsDeltaPct < 0 ? "down" : "flat";
  const deltaText = (k.requestsDeltaPct > 0 ? "+" : "") + k.requestsDeltaPct.toFixed(1) + "%";
  const budgetPct = Math.min(100, Number(k.budgetUtilizationPct || 0));
  const maxModel = Math.max(1, ...data.topModels.map((m) => m.requests));

  view.innerHTML = `
  ${pageHead({
    eyebrow: "Observability",
    title: "Access overview",
    sub: "Every call is attributable to an employee, a virtual key and an authorization decision.",
    actions: `
      <div class="seg" id="range-seg">
        ${[7, 14, 30].map((d) => `<button data-days="${d}" class="${state.days === d ? "on" : ""}">${d}d</button>`).join("")}
      </div>
      <a class="btn" href="#/alerts">${icon("alert", 14)} Alerts <span class="mono" style="color:var(--accent)">${k.openAlerts}</span></a>
      <a class="btn btn-primary" href="#/keys">${icon("key", 14)} Issue key</a>`,
  })}

  <div class="kpi-grid">
    <div class="kpi">
      <div class="kpi-label">Requests <em>24h</em></div>
      <div class="kpi-value">${num(k.requests24h)}</div>
      <div class="kpi-foot"><span class="delta ${deltaClass}">${deltaText}</span> vs prior 24h</div>
    </div>
    <div class="kpi">
      <div class="kpi-label">Spend <em>MTD</em></div>
      <div class="kpi-value">${money(k.spendMtd)}</div>
      <div class="progress"><span class="${progressClass(budgetPct)}" style="width:${barWidth(budgetPct)}%"></span></div>
      <div class="kpi-foot">of ${money(k.monthlyBudget)} budget</div>
    </div>
    <div class="kpi">
      <div class="kpi-label">Active employees</div>
      <div class="kpi-value">${num(k.activeEmployees)}</div>
      <div class="kpi-foot">${num(data.departments.length)} departments</div>
    </div>
    <div class="kpi">
      <div class="kpi-label">Active virtual keys</div>
      <div class="kpi-value">${num(k.activeKeys)}</div>
      <div class="kpi-foot">revocable at any time</div>
    </div>
    <div class="kpi">
      <div class="kpi-label">Denied <em>24h</em></div>
      <div class="kpi-value">${num(k.denied24h)}</div>
      <div class="kpi-foot">${k.errorRatePct.toFixed(1)}% failed or blocked</div>
    </div>
    <div class="kpi">
      <div class="kpi-label">p95 latency</div>
      <div class="kpi-value">${num(k.p95LatencyMs)}<span class="unit">ms</span></div>
      <div class="kpi-foot">${num(k.totalRequests30d)} requests / 30d</div>
    </div>
  </div>

  <div class="grid grid-2">
    <section class="card">
      <div class="card-head">
        <div>
          <div class="card-title">Request volume</div>
          <div class="card-caption">Daily gateway traffic and policy denials</div>
        </div>
        <div class="legend">
          <span><i style="background:#b6f36b"></i>Allowed</span>
          <span><i style="background:#ff7262"></i>Denied</span>
        </div>
      </div>
      <div class="chart-wrap">${chartSvg(data.series)}</div>
    </section>

    <section class="card">
      <div class="card-head">
        <div>
          <div class="card-title">Recent alerts</div>
          <div class="card-caption">Anomaly detector and budget signals</div>
        </div>
        <a class="card-link" href="#/alerts">View all</a>
      </div>
      ${data.alerts.length ? `<div class="alert-list">${data.alerts.map((a) => `
        <div class="alert-item">
          <div class="alert-icon ${esc(a.severity.toLowerCase())}">${icon("alert", 14)}</div>
          <div class="alert-body">
            <div class="alert-msg">${esc(a.message)}</div>
            <div class="alert-meta"><span>${esc(a.severity)}</span><span>${esc(a.status)}</span><span>${relTime(a.createdAt)}</span></div>
          </div>
        </div>`).join("")}</div>` : emptyState("No alerts yet.")}
    </section>
  </div>

  <div class="grid grid-2 mt">
    <section class="card">
      <div class="card-head">
        <div>
          <div class="card-title">Top models</div>
          <div class="card-caption">Last ${state.days} days · allowed traffic</div>
        </div>
        <a class="card-link" href="#/models">Catalog</a>
      </div>
      ${data.topModels.length ? `<div class="bar-list">${data.topModels.map((m, i) => `
        <div class="bar-row">
          <div class="bar-label"><span class="rank">${String(i + 1).padStart(2, "0")}</span>
            <span class="name">${esc(m.model)}</span><span class="prov">${esc(m.provider || "")}</span></div>
          <div class="bar-value">${num(m.requests)} · ${money(m.costUsd)}</div>
          <div class="bar-track"><span style="width:${Math.max(3, (m.requests / maxModel) * 100)}%"></span></div>
        </div>`).join("")}</div>` : emptyState("No model usage in this range.")}
    </section>

    <section class="card">
      <div class="card-head">
        <div>
          <div class="card-title">Department budgets</div>
          <div class="card-caption">Month-to-date spend against allocation</div>
        </div>
        <a class="card-link" href="#/employees">Manage</a>
      </div>
      <div class="bar-list">
        ${data.departments.map((d) => `
          <div class="bar-row">
            <div class="bar-label"><span class="name">${esc(d.name)}</span></div>
            <div class="bar-value">${money(d.spendMtd)} / ${money(d.budget)}</div>
            <div class="bar-track"><span class="${progressClass(d.utilizationPct)}" style="width:${barWidth(d.utilizationPct)}%"></span></div>
          </div>`).join("")}
      </div>
    </section>
  </div>

  <section class="card mt">
    <div class="card-head">
      <div>
        <div class="card-title">Recent denials</div>
        <div class="card-caption">Policy decisions that blocked a request</div>
      </div>
      <a class="card-link" href="#/requests">Open request log</a>
    </div>
    ${data.recentDenials.length ? `
      <div class="table-wrap">
        <table class="table">
          <thead><tr><th>Time</th><th>Employee</th><th>Model</th><th>Reason</th><th>Status</th></tr></thead>
          <tbody>${data.recentDenials.map((r) => `
            <tr class="clickable" data-request="${esc(r.id)}">
              <td class="nowrap" title="${esc(r.createdAt)}">${relTime(r.createdAt)}</td>
              <td><div class="cell-emp">${avatar(r.employee || "Unknown", true)}
                <div><div class="cell-main">${esc(r.employee || "Unknown")}</div><div class="cell-sub">${esc(r.employeeCode || "—")}</div></div></div></td>
              <td class="mono small">${esc(r.model || "—")}</td>
              <td class="small dim truncate" style="max-width:340px" title="${esc(r.denialReason || "")}">${esc(r.denialReason || "—")}</td>
              <td>${pill(r.decision)} <span class="mono small dim">${r.statusCode}</span></td>
            </tr>`).join("")}</tbody>
        </table>
      </div>` : emptyState("No denials recorded. Nice.")}
  </section>`;

  $$("[data-days]").forEach((button) => button.addEventListener("click", () => {
    state.days = Number(button.dataset.days);
    route(true);
  }));
  $$("[data-request]").forEach((row) => row.addEventListener("click", () => {
    const item = data.recentDenials.find((r) => r.id === row.dataset.request);
    if (item) showRequestDetail(item);
  }));
}

/* ---------------------------------------------------------- request log --- */

async function ensureModels() {
  if (!state.models) state.models = await api(API.models);
  return state.models;
}

async function renderRequests(view) {
  const models = await ensureModels().catch(() => []);
  const params = new URLSearchParams({
    page: String(state.requestPage),
    size: String(state.requestSize),
  });
  if (state.requestFilters.q) params.set("q", state.requestFilters.q);
  if (state.requestFilters.decision) params.set("decision", state.requestFilters.decision);
  if (state.requestFilters.model) params.set("model", state.requestFilters.model);

  const result = await api(`${API.requests}?${params.toString()}`);
  state.requestCache = new Map(result.items.map((r) => [r.id, r]));
  const from = result.total === 0 ? 0 : result.page * result.size + 1;
  const to = Math.min(result.total, (result.page + 1) * result.size);

  view.innerHTML = `
    ${pageHead({
      eyebrow: "Observability",
      title: "Request log",
      sub: "Forensic record of every gateway call, including denied attempts.",
      actions: `<a class="btn" href="#/alerts">${icon("alert", 14)} Alerts</a>`,
    })}
    <section class="card">
      <div class="filter-bar">
        <input class="input search" id="req-search" placeholder="Search employee, request id, model" value="${esc(state.requestFilters.q)}" />
        <select class="select" id="req-decision">
          <option value="">All decisions</option>
          ${["ALLOWED", "DENIED", "UPSTREAM_ERROR"].map((d) => `<option value="${d}" ${state.requestFilters.decision === d ? "selected" : ""}>${d.replace(/_/g, " ")}</option>`).join("")}
        </select>
        <select class="select" id="req-model">
          <option value="">All models</option>
          ${models.map((m) => `<option value="${esc(m.name)}" ${state.requestFilters.model === m.name ? "selected" : ""}>${esc(m.name)}</option>`).join("")}
        </select>
        <button class="btn btn-ghost" id="req-clear">Clear</button>
        <div class="spacer"></div>
        <span class="small dim mono">${num(result.total)} records</span>
      </div>
      ${result.items.length ? `
      <div class="table-wrap">
        <table class="table">
          <thead><tr>
            <th>Time</th><th>Employee</th><th>Virtual key</th><th>Model</th><th>Decision</th>
            <th class="right">Tokens</th><th class="right">Cost</th><th class="right">Latency</th><th>Status</th>
          </tr></thead>
          <tbody>
            ${result.items.map((r) => `
              <tr class="clickable" data-request="${esc(r.id)}">
                <td class="nowrap" title="${esc(fmtDateTime(r.createdAt))}">${relTime(r.createdAt)}</td>
                <td><div class="cell-emp">${avatar(r.employee || "Unknown", true)}
                  <div><div class="cell-main">${esc(r.employee || "Unknown")}</div>
                  <div class="cell-sub">${esc(r.department || "—")}</div></div></div></td>
                <td><div class="mono small">${esc(r.tokenPrefix || "—")}</div><div class="cell-sub">${esc(r.tokenName || "")}</div></td>
                <td class="mono small">${esc(r.model || "—")}</td>
                <td>${pill(r.decision)}</td>
                <td class="num right">${num(r.promptTokens + r.completionTokens)}</td>
                <td class="num right">${money(r.costUsd, 4)}</td>
                <td class="num right">${num(r.latencyMs)}ms</td>
                <td class="num">${r.statusCode}</td>
              </tr>`).join("")}
          </tbody>
        </table>
      </div>
      <div class="table-foot">
        <span>Showing ${from}–${to} of ${num(result.total)}</span>
        <div class="pager">
          <button class="btn btn-sm" id="req-prev" ${result.page === 0 ? "disabled" : ""}>Previous</button>
          <button class="btn btn-sm" id="req-next" ${to >= result.total ? "disabled" : ""}>Next</button>
        </div>
      </div>` : emptyState("No requests match these filters.")}
    </section>`;

  const search = $("#req-search");
  let timer;
  search.addEventListener("input", () => {
    clearTimeout(timer);
    timer = setTimeout(() => {
      state.requestFilters.q = search.value.trim();
      state.requestPage = 0;
      route();
    }, 320);
  });
  $("#req-decision").addEventListener("change", (e) => {
    state.requestFilters.decision = e.target.value;
    state.requestPage = 0;
    route();
  });
  $("#req-model").addEventListener("change", (e) => {
    state.requestFilters.model = e.target.value;
    state.requestPage = 0;
    route();
  });
  $("#req-clear").addEventListener("click", () => {
    state.requestFilters = { q: "", decision: "", model: "" };
    state.requestPage = 0;
    route();
  });
  $("#req-prev").addEventListener("click", () => {
    state.requestPage = Math.max(0, state.requestPage - 1);
    route();
  });
  $("#req-next").addEventListener("click", () => {
    state.requestPage += 1;
    route();
  });
  $$("[data-request]").forEach((row) => row.addEventListener("click", () => {
    const item = state.requestCache.get(row.dataset.request);
    if (item) showRequestDetail(item);
  }));
}

function showRequestDetail(r) {
  const row = (k, v) => `<div class="meta-row"><span class="k">${esc(k)}</span><span class="v">${v}</span></div>`;
  openModal({
    title: "Request detail",
    subtitle: r.requestId || "",
    wide: true,
    readOnly: true,
    body: `
      <div style="display:flex;gap:8px;margin-bottom:14px">${pill(r.decision)} ${pill(r.model || "model")} <span class="mono small dim">HTTP ${r.statusCode}</span></div>
      ${r.denialReason ? `<div class="callout" style="margin-bottom:14px">${esc(r.denialReason)}</div>` : ""}
      <div class="provider-meta">
        ${row("Employee", `${esc(r.employee || "Unknown")} <span class="dim">(${esc(r.employeeCode || "—")})</span>`)}
        ${row("Department", esc(r.department || "—"))}
        ${row("Virtual key", `<span class="mono">${esc(r.tokenPrefix || "—")}</span> ${esc(r.tokenName || "")}`)}
        ${row("Model", `<span class="mono">${esc(r.model || "—")}</span>`)}
        ${row("Provider", esc(r.provider || "—"))}
        ${row("Endpoint", `<span class="mono small">${esc(r.method)} ${esc(r.endpoint)}</span>`)}
        ${row("Prompt tokens", num(r.promptTokens))}
        ${row("Completion tokens", num(r.completionTokens))}
        ${row("Estimated cost", money(r.costUsd, 6))}
        ${row("Latency", num(r.latencyMs) + " ms")}
        ${row("Client IP", `<span class="mono">${esc(r.clientIp || "—")}</span>`)}
        ${row("Timestamp", esc(fmtDateTime(r.createdAt)))}
        ${row("Request ID", `<span class="mono small">${esc(r.requestId)}</span>`)}
      </div>`,
  });
}

/* ------------------------------------------------------------ employees --- */

async function ensureEmployees() {
  state.employees = await api(API.employees);
  return state.employees;
}

async function renderEmployees(view) {
  const [employees, departments] = await Promise.all([ensureEmployees(), api(API.departments)]);
  state.departments = departments;

  view.innerHTML = `
    ${pageHead({
      eyebrow: "Governance",
      title: "Employees & budgets",
      sub: "Lifecycle state is authoritative. Suspending or offboarding an employee revokes every virtual key instantly.",
      actions: `<button class="btn" id="add-dept">${icon("building", 14)} New department</button>
                <button class="btn btn-primary" id="add-employee">${icon("plus", 14)} Add employee</button>`,
    })}
    <section class="card">
      <div class="table-wrap">
        <table class="table">
          <thead><tr>
            <th>Employee</th><th>Department</th><th>Role</th><th>Status</th>
            <th class="right">Active keys</th><th class="right">Requests 30d</th><th class="right">Spend MTD</th><th class="right">Actions</th>
          </tr></thead>
          <tbody>
            ${employees.map((e) => `
              <tr>
                <td><div class="cell-emp">${avatar(e.fullName, true)}
                  <div><div class="cell-main">${esc(e.fullName)}</div>
                  <div class="cell-sub">${esc(e.employeeCode)} · ${esc(e.email)}</div></div></div></td>
                <td class="small">${esc(e.department)}</td>
                <td class="small dim">${esc(e.role)}</td>
                <td>${pill(e.status)}</td>
                <td class="num right">${num(e.activeKeys)}</td>
                <td class="num right">${num(e.requests30d)}</td>
                <td class="num right">${money(e.spendMtd)}</td>
                <td class="right nowrap">
                  ${e.status === "ACTIVE"
                    ? `<button class="btn btn-sm" data-status="SUSPENDED" data-id="${esc(e.id)}" data-name="${esc(e.fullName)}">Suspend</button>`
                    : `<button class="btn btn-sm" data-status="ACTIVE" data-id="${esc(e.id)}" data-name="${esc(e.fullName)}">Activate</button>`}
                  ${e.status !== "OFFBOARDED"
                    ? `<button class="btn btn-sm btn-danger" data-status="OFFBOARDED" data-id="${esc(e.id)}" data-name="${esc(e.fullName)}">Offboard</button>`
                    : ""}
                </td>
              </tr>`).join("")}
          </tbody>
        </table>
      </div>
    </section>

    <section class="card mt">
      <div class="card-head">
        <div><div class="card-title">Department budgets</div>
        <div class="card-caption">Monthly spend ceilings enforced at the gateway</div></div>
      </div>
      <div class="table-wrap">
        <table class="table">
          <thead><tr><th>Department</th><th>Code</th><th class="right">Employees</th><th class="right">Spend MTD</th><th>Utilization</th><th class="right">Monthly budget</th><th class="right"></th></tr></thead>
          <tbody>
            ${departments.map((d) => `
              <tr>
                <td class="cell-main">${esc(d.name)}</td>
                <td class="mono small dim">${esc(d.code)}</td>
                <td class="num right">${num(d.employees)}</td>
                <td class="num right">${money(d.spendMtd)}</td>
                <td style="min-width:150px">
                  <div class="progress" style="margin-top:0"><span class="${progressClass(d.utilizationPct)}" style="width:${barWidth(d.utilizationPct)}%"></span></div>
                  <div class="cell-sub mono">${d.utilizationPct.toFixed(1)}%</div>
                </td>
                <td class="num right">${money(d.monthlyBudgetUsd)}</td>
                <td class="right"><button class="btn btn-sm" data-budget="${esc(d.id)}" data-name="${esc(d.name)}" data-value="${esc(d.monthlyBudgetUsd)}">Edit</button></td>
              </tr>`).join("")}
          </tbody>
        </table>
      </div>
    </section>`;

  $("#add-employee").addEventListener("click", () => openAddEmployee(departments));
  $("#add-dept").addEventListener("click", openAddDepartment);

  $$("[data-status]").forEach((button) => button.addEventListener("click", () => {
    const { id, name, status } = button.dataset;
    const verb = status === "OFFBOARDED" ? "Offboard" : status === "SUSPENDED" ? "Suspend" : "Reactivate";
    confirmModal({
      title: `${verb} ${name}`,
      message: status === "ACTIVE"
        ? "The employee will be able to authenticate again. They will still need a valid virtual key."
        : "All active virtual keys belonging to this employee will be revoked immediately and every subsequent gateway request will be rejected.",
      confirmText: verb,
      danger: status !== "ACTIVE",
      onSubmit: async (reason, showError) => {
        try {
          await api(`/api/admin/employees/${id}/status`, { method: "PATCH", body: { status, reason: reason || null } });
          toast(`${name} is now ${status.toLowerCase()}.`);
          route();
        } catch (err) { showError(err.message); }
      },
    });
  }));

  $$("[data-budget]").forEach((button) => button.addEventListener("click", () => {
    openModal({
      title: `Budget · ${button.dataset.name}`,
      subtitle: "Enforced against month-to-date allowed spend",
      submitText: "Update budget",
      body: `<div class="field"><label for="budget">Monthly budget (USD)</label>
        <input class="input" id="budget" name="budget" type="number" min="0" step="0.01" value="${esc(button.dataset.value)}" required /></div>`,
      onSubmit: async (values, showError) => {
        try {
          await api(`/api/admin/departments/${button.dataset.budget}/budget`, {
            method: "PATCH", body: { monthlyBudgetUsd: Number(values.budget) },
          });
          toast("Department budget updated.");
          route();
        } catch (err) { showError(err.message); }
      },
    });
  }));
}

function departmentOptions(departments) {
  return departments.map((d) => `<option value="${esc(d.id)}">${esc(d.name)} (${esc(d.code)})</option>`).join("");
}

function openAddEmployee(departments) {
  openModal({
    title: "Add employee",
    subtitle: "Creates an identity and login. Issue virtual keys separately.",
    submitText: "Create employee",
    body: `
      <div class="field-row">
        <div class="field"><label for="employeeCode">Employee code</label>
          <input class="input" id="employeeCode" name="employeeCode" placeholder="EMP008" maxlength="32" required /></div>
        <div class="field"><label for="role">Role</label>
          <select class="select" id="role" name="role"><option value="EMPLOYEE">Employee</option><option value="MANAGER">Manager</option><option value="ADMIN">Administrator</option></select></div>
      </div>
      <div class="field"><label for="fullName">Full name</label>
        <input class="input" id="fullName" name="fullName" placeholder="Ada Lovelace" maxlength="160" required /></div>
      <div class="field"><label for="email">Work email</label>
        <input class="input" id="email" name="email" type="email" placeholder="ada@company.com" required /></div>
      <div class="field"><label for="departmentId">Department</label>
        <select class="select" id="departmentId" name="departmentId" required>${departmentOptions(departments)}</select></div>
      <div class="field"><label for="password">Temporary password <span class="hint">min 12 characters</span></label>
        <input class="input" id="password" name="password" type="password" minlength="12" required autocomplete="new-password" /></div>`,
    onSubmit: async (values, showError) => {
      try {
        await api(API.employees, {
          method: "POST",
          body: {
            employeeCode: values.employeeCode.trim(),
            fullName: values.fullName.trim(),
            email: values.email.trim(),
            departmentId: values.departmentId,
            role: values.role,
            password: values.password,
          },
        });
        toast("Employee created.");
        state.employees = null;
        route();
      } catch (err) { showError(err.message); }
    },
  });
}

function openAddDepartment() {
  openModal({
    title: "New department",
    submitText: "Create department",
    body: `
      <div class="field-row">
        <div class="field"><label for="code">Code</label><input class="input" id="code" name="code" placeholder="FIN" maxlength="32" required /></div>
        <div class="field"><label for="name">Name</label><input class="input" id="name" name="name" placeholder="Finance" maxlength="120" required /></div>
      </div>
      <div class="field"><label for="budget">Monthly budget (USD)</label>
        <input class="input" id="budget" name="budget" type="number" min="0" step="0.01" value="1000.00" required /></div>`,
    onSubmit: async (values, showError) => {
      try {
        await api(API.departments, {
          method: "POST",
          body: { code: values.code.trim(), name: values.name.trim(), monthlyBudgetUsd: Number(values.budget) },
        });
        toast("Department created.");
        route();
      } catch (err) { showError(err.message); }
    },
  });
}

/* ---------------------------------------------------------------- keys ---- */

function scopeLabel(models) {
  if (!models || models.length === 0 || models.includes("*")) return "All catalog models";
  return models.join(", ");
}

async function renderKeys(view) {
  const [tokens, employees, models] = await Promise.all([
    api(API.tokens), ensureEmployees(), ensureModels().catch(() => []),
  ]);

  view.innerHTML = `
    ${pageHead({
      eyebrow: "Governance",
      title: "Virtual keys",
      sub: "Opaque, hashed credentials bound to an employee. The plaintext is shown exactly once.",
      actions: `<button class="btn btn-primary" id="issue-key">${icon("plus", 14)} Issue virtual key</button>`,
    })}
    <section class="card">
      ${tokens.length ? `
      <div class="table-wrap">
        <table class="table">
          <thead><tr>
            <th>Key</th><th>Owner</th><th>Model scope</th><th>Limits</th><th>Status</th>
            <th>Last used</th><th class="right">30d traffic</th><th class="right">Actions</th>
          </tr></thead>
          <tbody>
            ${tokens.map((t) => `
              <tr>
                <td><div class="mono small" style="color:var(--text)">${esc(t.prefix)}</div>
                  <div class="cell-sub">${esc(t.name)}</div></td>
                <td><div class="cell-main">${esc(t.ownerName)}</div>
                  <div class="cell-sub">${esc(t.employeeCode)} · ${esc(t.department)}</div></td>
                <td class="small ${scopeLabel(t.allowedModels) === "All catalog models" ? "dim" : ""}">${esc(scopeLabel(t.allowedModels))}</td>
                <td class="small dim">${t.rateLimitPerMinute}/min<br/>${money(t.monthlyBudgetUsd)} / mo</td>
                <td>${pill(t.status)}
                  ${t.expiresAt ? `<div class="cell-sub">expires ${fmtDate(t.expiresAt)}</div>` : ""}</td>
                <td class="small dim">${t.lastUsedAt ? relTime(t.lastUsedAt) : "never"}</td>
                <td class="num right">${num(t.requests30d)}<div class="cell-sub">${money(t.spendMtd)}</div></td>
                <td class="right nowrap">
                  ${t.status === "ACTIVE" ? `
                    <button class="btn btn-sm" data-rotate="${esc(t.id)}" data-name="${esc(t.name)}">Rotate</button>
                    <button class="btn btn-sm btn-danger" data-revoke="${esc(t.id)}" data-name="${esc(t.name)}">Revoke</button>` : `<span class="small dim truncate" style="display:inline-block;max-width:170px" title="${esc(t.revokedReason || t.status)}">${esc(t.revokedReason || t.status)}</span>`}
                </td>
              </tr>`).join("")}
          </tbody>
        </table>
      </div>` : emptyState("No virtual keys have been issued yet.")}
    </section>

    <section class="card mt">
      <div class="card-head">
        <div><div class="card-title">How a gateway call works</div>
          <div class="card-caption">The employee token authorizes the gateway; it is not the provider key.</div></div>
      </div>
      <div class="code-block">curl -s http://localhost:8080/gateway/v1/chat/completions \\
  -H "Authorization: Bearer kv_live_..." \\
  -H "Content-Type: application/json" \\
  -d '{"model":"mock-fast-1","messages":[{"role":"user","content":"Summarize the access policy."}]}'</div>
      <p class="small dim" style="margin-top:10px">KeyVault validates the key hash, evaluates policy, decrypts the upstream credential and records
        tokens, latency and cost against this employee.</p>
    </section>`;

  $("#issue-key").addEventListener("click", () => openIssueKey(employees, models, false));

  $$("[data-revoke]").forEach((button) => button.addEventListener("click", () => {
    confirmModal({
      title: `Revoke ${button.dataset.name}`,
      message: "This cannot be undone. In-flight requests may complete, but every new request using this key will be rejected immediately.",
      confirmText: "Revoke key",
      danger: true,
      onSubmit: async (reason, showError) => {
        try {
          await api(`/api/admin/tokens/${button.dataset.revoke}/revoke`, {
            method: "POST", body: { reason: reason || "Revoked by administrator" },
          });
          toast("Virtual key revoked.");
          route();
        } catch (err) { showError(err.message); }
      },
    });
  }));

  $$("[data-rotate]").forEach((button) => button.addEventListener("click", () => {
    confirmModal({
      title: `Rotate ${button.dataset.name}`,
      message: "A replacement key with identical scope and limits will be issued, and this key will be revoked. Copy the new secret when it appears.",
      confirmText: "Rotate key",
      reason: false,
      onSubmit: async (reason, showError) => {
        try {
          const created = await api(`/api/admin/tokens/${button.dataset.rotate}/rotate`, { method: "POST" });
          showSecret(created, "Rotation complete");
          route();
        } catch (err) { showError(err.message); }
      },
    });
  }));
}

function openIssueKey(employees, models, self) {
  const active = employees.filter((e) => e.status !== "OFFBOARDED");
  openModal({
    title: self ? "Issue a personal key" : "Issue virtual key",
    subtitle: "The raw key is displayed once. Store it in a secret manager, never in source control.",
    submitText: "Issue key",
    body: `
      ${self ? "" : `<div class="field"><label for="userId">Employee</label>
        <select class="select" id="userId" name="userId" required>
          ${active.map((e) => `<option value="${esc(e.id)}">${esc(e.fullName)} · ${esc(e.employeeCode)} (${esc(e.department)})</option>`).join("")}
        </select></div>`}
      <div class="field"><label for="name">Application name</label>
        <input class="input" id="name" name="name" placeholder="Internal AI assistant" maxlength="120" required /></div>
      <div class="field"><label for="allowedModels">Model scope <span class="hint">comma-separated, * for all</span></label>
        <input class="input" id="allowedModels" name="allowedModels" placeholder="gpt-4.1, mock-fast-1" list="model-list" />
        <datalist id="model-list">${models.map((m) => `<option value="${esc(m.name)}"></option>`).join("")}</datalist></div>
      <div class="field-row">
        <div class="field"><label for="rateLimit">Rate limit / minute</label>
          <input class="input" id="rateLimit" name="rateLimit" type="number" min="1" max="10000" value="60" required /></div>
        <div class="field"><label for="budget">Monthly budget (USD)</label>
          <input class="input" id="budget" name="budget" type="number" min="0" step="0.01" value="50.00" required /></div>
      </div>
      <div class="field-row">
        <div class="field"><label for="expiryDays">Expires in (days) <span class="hint">blank = never</span></label>
          <input class="input" id="expiryDays" name="expiryDays" type="number" min="1" max="365" placeholder="90" /></div>
        <div class="field"><label for="ipAllowlist">IP allowlist <span class="hint">optional, CIDR ok</span></label>
          <input class="input" id="ipAllowlist" name="ipAllowlist" placeholder="10.0.0.0/8" /></div>
      </div>`,
    onSubmit: async (values, showError) => {
      const payload = {
        ...(self ? {} : { userId: values.userId }),
        name: values.name.trim(),
        allowedModels: values.allowedModels.trim() || "*",
        rateLimitPerMinute: Number(values.rateLimit),
        monthlyBudgetUsd: Number(values.budget),
        ipAllowlist: values.ipAllowlist.trim() || null,
        expiresAt: values.expiryDays ? new Date(Date.now() + Number(values.expiryDays) * 86400000).toISOString() : null,
      };
      try {
        const created = await api(self ? API.myTokens : API.tokens, { method: "POST", body: payload });
        showSecret(created, "Key issued");
        route();
      } catch (err) { showError(err.message); }
    },
  });
}

function showSecret(created, title) {
  setTimeout(() => {
    openModal({
      title: title || "Key issued",
      subtitle: "Copy this secret now. It cannot be retrieved again.",
      readOnly: true,
      body: `
        <div class="copy-row">
          <div class="secret-box" id="secret-value">${esc(created.rawToken)}</div>
          <button class="btn" id="copy-secret" type="button">${icon("copy", 14)} Copy</button>
        </div>
        <div class="callout" style="margin-top:14px">
          KeyVault stores only an HMAC-SHA256 hash of this value. The provider credential is never included in the token.
          ${created.summary ? `<br/><br/><span class="mono small">${esc(created.summary.prefix)} · ${esc(created.summary.name)} · ${esc(created.summary.ownerName || "")}</span>` : ""}
        </div>`,
    });
    $("#copy-secret").addEventListener("click", async () => {
      try {
        await navigator.clipboard.writeText(created.rawToken);
        toast("Key copied to clipboard.");
      } catch {
        const range = document.createRange();
        range.selectNodeContents($("#secret-value"));
        const sel = window.getSelection();
        sel.removeAllRanges();
        sel.addRange(range);
        toast("Select and copy the highlighted key.", "warn");
      }
    });
  }, 60);
}

/* ----------------------------------------------------------- providers ---- */

async function renderProviders(view) {
  const providers = await api(API.providers);
  view.innerHTML = `
    ${pageHead({
      eyebrow: "Governance",
      title: "Upstream providers",
      sub: "Provider credentials are encrypted with AES-256-GCM and injected only inside the gateway.",
      actions: `<button class="btn btn-primary" id="add-provider">${icon("plus", 14)} Add provider</button>`,
    })}
    <div class="provider-grid">
      ${providers.map((p) => `
        <section class="card provider-card">
          <div class="provider-head">
            <div class="provider-logo ${p.enabled ? "on" : ""}">${esc(p.displayName.slice(0, 2))}</div>
            <div style="flex:1;min-width:0">
              <div class="provider-name">${esc(p.displayName)}
                ${p.enabled ? "" : `<span class="pill pill-suspended">disabled</span>`}</div>
              <div class="provider-code">${esc(p.code)} · ${esc(p.authType)}</div>
            </div>
            <button class="switch ${p.enabled ? "on" : ""}" data-provider-toggle="${esc(p.id)}" data-enabled="${p.enabled}" aria-label="Toggle provider"></button>
          </div>
          <div class="provider-meta">
            <div class="meta-row"><span class="k">Base URL</span><span class="v mono small truncate">${esc(p.baseUrl)}</span></div>
            <div class="meta-row"><span class="k">Credentials</span><span class="v">${p.credential
              ? `<span class="masked">••••${esc(p.credential.lastFour)}</span> <span class="dim small">${esc(p.credential.label)}</span>`
              : `<span class="cred-warn">${icon("alert", 12)} Not configured</span>`}</span></div>
            <div class="meta-row"><span class="k">Last rotated</span><span class="v small dim">${p.credential ? relTime(p.credential.lastRotatedAt) : "—"}</span></div>
            <div class="meta-row"><span class="k">Catalog</span><span class="v small dim">${num(p.modelCount)} models</span></div>
          </div>
          <div class="provider-actions">
            <button class="btn btn-sm" data-credential="${esc(p.id)}" data-name="${esc(p.displayName)}" data-existing="${p.credential ? "1" : "0"}">
              ${p.credential ? "Rotate credential" : "Add credential"}</button>
            ${p.credential ? `<button class="btn btn-sm btn-danger" data-disable-cred="${esc(p.id)}" data-cred-id="${esc(p.credential.id)}">Disable</button>` : ""}
          </div>
        </section>`).join("")}
    </div>`;

  $("#add-provider").addEventListener("click", openAddProvider);

  $$("[data-provider-toggle]").forEach((el) => el.addEventListener("click", async () => {
    const enabled = el.dataset.enabled === "true";
    try {
      await api(`/api/admin/providers/${el.dataset.providerToggle}/enabled`, {
        method: "PATCH", body: { enabled: !enabled },
      });
      toast(`Provider ${enabled ? "disabled" : "enabled"}.`);
      route();
    } catch (err) { toast(err.message, "error"); }
  }));

  $$("[data-credential]").forEach((button) => button.addEventListener("click", () => {
    openModal({
      title: `${button.dataset.existing === "1" ? "Rotate" : "Add"} credential · ${button.dataset.name}`,
      subtitle: "The secret is encrypted before it touches the database and is never returned by any API.",
      submitText: "Store credential",
      body: `
        <div class="field"><label for="label">Label</label>
          <input class="input" id="label" name="label" placeholder="Production key" maxlength="120" /></div>
        <div class="field"><label for="secret">Provider secret</label>
          <input class="input" id="secret" name="secret" type="password" placeholder="sk-..." minlength="8" required autocomplete="off" />
          <span class="hint">Only the last four characters are retained for display.</span></div>
        <div class="callout">Rotation retires the previous secret but keeps its record for audit.</div>`,
      onSubmit: async (values, showError) => {
        try {
          await api(`/api/admin/providers/${button.dataset.credential}/credentials`, {
            method: "POST", body: { label: values.label || null, secret: values.secret },
          });
          toast("Credential stored and encrypted.");
          route();
        } catch (err) { showError(err.message); }
      },
    });
  }));

  $$("[data-disable-cred]").forEach((button) => button.addEventListener("click", () => {
    confirmModal({
      title: "Disable active credential",
      message: "Requests routed to this provider will fail with 503 until another credential is added.",
      confirmText: "Disable credential",
      danger: true,
      reason: false,
      onSubmit: async (reason, showError) => {
        try {
          await api(`/api/admin/providers/${button.dataset.disableCred}/credentials/${button.dataset.credId}/disable`, { method: "POST" });
          toast("Credential disabled.");
          route();
        } catch (err) { showError(err.message); }
      },
    });
  }));
}

function openAddProvider() {
  openModal({
    title: "Add provider",
    subtitle: "Any HTTP API can be governed, not only AI vendors.",
    submitText: "Create provider",
    body: `
      <div class="field-row">
        <div class="field"><label for="code">Code</label><input class="input" id="code" name="code" placeholder="acme-api" maxlength="48" required /></div>
        <div class="field"><label for="displayName">Display name</label><input class="input" id="displayName" name="displayName" placeholder="Acme API" required /></div>
      </div>
      <div class="field"><label for="baseUrl">Base URL</label><input class="input" id="baseUrl" name="baseUrl" placeholder="https://api.acme.com/v1" required /></div>
      <div class="field-row">
        <div class="field"><label for="authType">Auth style</label>
          <select class="select" id="authType" name="authType">
            <option value="BEARER">Bearer token</option><option value="HEADER">Custom header</option><option value="QUERY">Query parameter</option>
          </select></div>
        <div class="field"><label for="authHeaderName">Header name <span class="hint">HEADER mode</span></label>
          <input class="input" id="authHeaderName" name="authHeaderName" placeholder="x-api-key" /></div>
      </div>
      <div class="field"><label for="authPrefix">Value prefix <span class="hint">e.g. Bearer</span></label>
        <input class="input" id="authPrefix" name="authPrefix" placeholder="Bearer" /></div>`,
    onSubmit: async (values, showError) => {
      try {
        await api(API.providers, {
          method: "POST",
          body: {
            code: values.code.trim(),
            displayName: values.displayName.trim(),
            baseUrl: values.baseUrl.trim(),
            authType: values.authType,
            authHeaderName: values.authHeaderName.trim() || null,
            authQueryParam: null,
            authPrefix: values.authPrefix.trim() || null,
            enabled: true,
          },
        });
        toast("Provider created.");
        route();
      } catch (err) { showError(err.message); }
    },
  });
}

/* -------------------------------------------------------------- models ---- */

async function renderModels(view) {
  const [models, providers] = await Promise.all([api(API.models), api(API.providers)]);
  view.innerHTML = `
    ${pageHead({
      eyebrow: "Governance",
      title: "Model catalog",
      sub: "Prices drive cost attribution; enabled flags decide what the gateway will route.",
      actions: `<button class="btn btn-primary" id="add-model">${icon("plus", 14)} Add model</button>`,
    })}
    <section class="card">
      <div class="table-wrap">
        <table class="table">
          <thead><tr><th>Model</th><th>Provider</th><th class="right">Context</th><th class="right">Input / 1K</th>
            <th class="right">Output / 1K</th><th class="right">30d requests</th><th class="right">30d cost</th><th class="right">Routable</th></tr></thead>
          <tbody>
            ${models.map((m) => `
              <tr>
                <td><div class="cell-main mono">${esc(m.name)}</div><div class="cell-sub">${esc(m.displayName)}</div></td>
                <td class="small">${esc(m.providerName)}</td>
                <td class="num right">${m.contextWindow ? num(m.contextWindow) : "—"}</td>
                <td class="num right">${money(m.inputCostPer1k, 4)}</td>
                <td class="num right">${money(m.outputCostPer1k, 4)}</td>
                <td class="num right">${num(m.requests30d)}</td>
                <td class="num right">${money(m.cost30d)}</td>
                <td class="right"><button class="switch ${m.enabled ? "on" : ""}" data-model-toggle="${esc(m.id)}" data-enabled="${m.enabled}" aria-label="Toggle model"></button></td>
              </tr>`).join("")}
          </tbody>
        </table>
      </div>
    </section>`;

  $("#add-model").addEventListener("click", () => openModal({
    title: "Add model",
    subtitle: "Costs are USD per 1,000 tokens.",
    submitText: "Add model",
    body: `
      <div class="field"><label for="providerId">Provider</label>
        <select class="select" id="providerId" name="providerId" required>
          ${providers.map((p) => `<option value="${esc(p.id)}">${esc(p.displayName)}</option>`).join("")}
        </select></div>
      <div class="field-row">
        <div class="field"><label for="name">Model name</label><input class="input" id="name" name="name" placeholder="gpt-4.1-mini" required /></div>
        <div class="field"><label for="displayName">Display name</label><input class="input" id="displayName" name="displayName" placeholder="GPT-4.1 mini" /></div>
      </div>
      <div class="field-row">
        <div class="field"><label for="inputCost">Input cost / 1K</label><input class="input" id="inputCost" name="inputCost" type="number" min="0" step="0.000001" value="0.002" required /></div>
        <div class="field"><label for="outputCost">Output cost / 1K</label><input class="input" id="outputCost" name="outputCost" type="number" min="0" step="0.000001" value="0.008" required /></div>
      </div>
      <div class="field"><label for="contextWindow">Context window</label><input class="input" id="contextWindow" name="contextWindow" type="number" min="1" placeholder="128000" /></div>`,
    onSubmit: async (values, showError) => {
      try {
        await api(API.models, {
          method: "POST",
          body: {
            providerId: values.providerId,
            name: values.name.trim(),
            displayName: values.displayName.trim() || null,
            inputCostPer1k: Number(values.inputCost),
            outputCostPer1k: Number(values.outputCost),
            contextWindow: values.contextWindow ? Number(values.contextWindow) : null,
          },
        });
        toast("Model added.");
        state.models = null;
        route();
      } catch (err) { showError(err.message); }
    },
  }));

  $$("[data-model-toggle]").forEach((el) => el.addEventListener("click", async () => {
    const enabled = el.dataset.enabled === "true";
    try {
      await api(`/api/admin/models/${el.dataset.modelToggle}/enabled`, {
        method: "PATCH", body: { enabled: !enabled },
      });
      toast(`Model ${enabled ? "disabled" : "enabled"}.`);
      state.models = null;
      route();
    } catch (err) { toast(err.message, "error"); }
  }));
}

/* --------------------------------------------------------------- audit ---- */

async function renderAudit(view) {
  const pageSize = 25;
  const result = await api(`${API.audit}?page=${state.auditPage}&size=${pageSize}`);
  const from = result.total === 0 ? 0 : result.page * result.size + 1;
  const to = Math.min(result.total, (result.page + 1) * result.size);

  view.innerHTML = `
    ${pageHead({
      eyebrow: "Trust",
      title: "Audit trail",
      sub: "Append-only events linked by SHA-256. Any edit, deletion or reorder breaks verification.",
      actions: `<button class="btn" id="verify-chain">${icon("shield", 14)} Verify chain</button>
                <a class="btn" href="/api/admin/audit/export">${icon("download", 14)} Export CSV</a>`,
    })}
    <div id="verify-banner"></div>
    <section class="card">
      <div class="table-wrap">
        <table class="table">
          <thead><tr><th>Seq</th><th>Time</th><th>Actor</th><th>Action</th><th>Target</th><th>IP</th><th>Record hash</th></tr></thead>
          <tbody>
            ${result.items.map((e) => `
              <tr>
                <td class="num">${e.seq}</td>
                <td class="nowrap small" title="${esc(fmtDateTime(e.createdAt))}">${relTime(e.createdAt)}</td>
                <td class="small">${esc(e.actorEmail || "system")}</td>
                <td><span class="mono small" style="color:var(--text-dim)">${esc(e.actionType)}</span></td>
                <td class="small dim truncate" style="max-width:260px" title="${esc((e.targetType || "") + " " + (e.targetId || "") + " " + (e.metadata || ""))}">
                  ${esc(e.targetType || "—")} <span class="mono" style="font-size:10px">${esc((e.targetId || "").slice(0, 8))}</span></td>
                <td class="num small dim">${esc(e.ip || "—")}</td>
                <td><span class="audit-hash" title="${esc(e.hash)}">${esc((e.hash || "").slice(0, 16))}…</span></td>
              </tr>`).join("")}
          </tbody>
        </table>
      </div>
      <div class="table-foot">
        <span>Showing ${from}–${to} of ${num(result.total)} records</span>
        <div class="pager">
          <button class="btn btn-sm" id="audit-prev" ${result.page === 0 ? "disabled" : ""}>Previous</button>
          <button class="btn btn-sm" id="audit-next" ${to >= result.total ? "disabled" : ""}>Next</button>
        </div>
      </div>
    </section>`;

  $("#verify-chain").addEventListener("click", async () => {
    const banner = $("#verify-banner");
    banner.innerHTML = `<div class="verify-banner"><span class="mono">verifying…</span></div>`;
    try {
      const result = await api(API.auditVerify);
      banner.innerHTML = `
        <div class="verify-banner ${result.valid ? "" : "broken"}">
          ${icon(result.valid ? "check" : "alert", 15)}
          <span>${result.valid
            ? `Chain intact across ${num(result.records)} records. Head ${esc((result.headHash || "").slice(0, 12))}…`
            : `Verification failed: ${esc(result.message || "unknown break")}`}</span>
          <span class="mono">${esc(fmtDateTime(result.checkedAt))}</span>
        </div>`;
    } catch (err) {
      banner.innerHTML = `<div class="verify-banner broken">${icon("alert", 15)} ${esc(err.message)}</div>`;
    }
  });
  $("#audit-prev").addEventListener("click", () => {
    state.auditPage = Math.max(0, state.auditPage - 1);
    route();
  });
  $("#audit-next").addEventListener("click", () => {
    state.auditPage += 1;
    route();
  });
}

/* -------------------------------------------------------------- alerts ---- */

async function renderAlerts(view) {
  const alerts = await api(API.alerts);
  const open = alerts.filter((a) => a.status === "OPEN");
  const ack = alerts.filter((a) => a.status === "ACKNOWLEDGED");
  const resolved = alerts.filter((a) => a.status === "RESOLVED");

  view.innerHTML = `
    ${pageHead({
      eyebrow: "Observability",
      title: "Anomaly alerts",
      sub: "Statistical detection compares 15-minute bursts against each key's own 7-day baseline.",
      actions: `<button class="btn" id="scan-now">${icon("bolt", 14)} Run detection scan</button>`,
    })}
    <div class="kpi-grid" style="grid-template-columns:repeat(3,minmax(0,1fr))">
      <div class="kpi"><div class="kpi-label">Open</div><div class="kpi-value">${num(open.length)}</div><div class="kpi-foot">needs review</div></div>
      <div class="kpi"><div class="kpi-label">Acknowledged</div><div class="kpi-value">${num(ack.length)}</div><div class="kpi-foot">being investigated</div></div>
      <div class="kpi"><div class="kpi-label">Resolved</div><div class="kpi-value">${num(resolved.length)}</div><div class="kpi-foot">closed alerts</div></div>
    </div>
    <section class="card">
      ${alerts.length ? `<div class="alert-list" style="gap:0">${alerts.map((a) => `
        <div class="alert-item" style="padding:16px 0;align-items:flex-start">
          <div class="alert-icon ${esc(a.severity.toLowerCase())}">${icon("alert", 14)}</div>
          <div class="alert-body" style="flex:1">
            <div style="display:flex;gap:8px;align-items:center;flex-wrap:wrap;margin-bottom:5px">
              ${pill(a.severity)} ${pill(a.status)}
              <span class="mono small dim">${esc(a.type)}</span>
              <span class="small dim">· ${relTime(a.createdAt)}</span>
            </div>
            <div class="alert-msg" style="font-size:12.5px;color:var(--text)">${esc(a.message)}</div>
            <div class="alert-meta" style="margin-top:6px">
              <span>observed <span class="mono">${num(a.observedValue)}</span></span>
              <span>baseline <span class="mono">${num(a.baselineValue)}</span></span>
              ${a.resolvedAt ? `<span>resolved ${relTime(a.resolvedAt)}</span>` : ""}
            </div>
          </div>
          <div class="nowrap" style="display:flex;gap:7px">
            ${a.status === "OPEN" ? `<button class="btn btn-sm" data-ack="${esc(a.id)}">Acknowledge</button>` : ""}
            ${a.status !== "RESOLVED" ? `<button class="btn btn-sm btn-danger" data-resolve="${esc(a.id)}">Resolve</button>` : ""}
          </div>
        </div>`).join("")}</div>` : emptyState("No alerts have been raised.")}
    </section>`;

  $("#scan-now").addEventListener("click", async (event) => {
    const button = event.currentTarget;
    button.disabled = true;
    try {
      const result = await api(API.anomalyScan, { method: "POST" });
      toast(result.alertsCreated > 0
        ? `${result.alertsCreated} new anomaly alert${result.alertsCreated === 1 ? "" : "s"} raised.`
        : "Scan complete. No anomalies above threshold.", result.alertsCreated > 0 ? "warn" : "ok");
      loadAlertBadge();
      route();
    } catch (err) { toast(err.message, "error"); } finally { button.disabled = false; }
  });

  $$("[data-ack]").forEach((button) => button.addEventListener("click", async () => {
    try {
      await api(`/api/admin/alerts/${button.dataset.ack}/acknowledge`, { method: "POST" });
      toast("Alert acknowledged.");
      route();
    } catch (err) { toast(err.message, "error"); }
  }));
  $$("[data-resolve]").forEach((button) => button.addEventListener("click", async () => {
    try {
      await api(`/api/admin/alerts/${button.dataset.resolve}/resolve`, { method: "POST" });
      toast("Alert resolved.");
      loadAlertBadge();
      route();
    } catch (err) { toast(err.message, "error"); }
  }));
}

/* ----------------------------------------------------------- my access ---- */

async function renderMyAccess(view) {
  const tokens = await api(API.myTokens);
  const active = tokens.filter((t) => t.status === "ACTIVE");
  const spend = tokens.reduce((sum, t) => sum + Number(t.spendMtd || 0), 0);
  const requests = tokens.reduce((sum, t) => sum + Number(t.requests30d || 0), 0);

  view.innerHTML = `
    ${pageHead({
      eyebrow: "Self service",
      title: "My API access",
      sub: "Your personal virtual keys. Provider credentials are never exposed to you or your applications.",
      actions: `<button class="btn btn-primary" id="my-issue">${icon("plus", 14)} Create key</button>`,
    })}
    <div class="kpi-grid" style="grid-template-columns:repeat(4,minmax(0,1fr))">
      <div class="kpi"><div class="kpi-label">Employee</div><div class="kpi-value" style="font-size:18px">${esc(state.user.fullName)}</div><div class="kpi-foot">${esc(state.user.employeeCode)} · ${esc(state.user.department)}</div></div>
      <div class="kpi"><div class="kpi-label">Active keys</div><div class="kpi-value">${num(active.length)}</div><div class="kpi-foot">of ${num(tokens.length)} total</div></div>
      <div class="kpi"><div class="kpi-label">Requests 30d</div><div class="kpi-value">${num(requests)}</div><div class="kpi-foot">attributed to you</div></div>
      <div class="kpi"><div class="kpi-label">Spend MTD</div><div class="kpi-value">${money(spend)}</div><div class="kpi-foot">estimated provider cost</div></div>
    </div>
    <section class="card">
      <div class="card-head"><div><div class="card-title">Your virtual keys</div>
        <div class="card-caption">Revoke a key immediately if it is exposed.</div></div></div>
      ${tokens.length ? `<div class="table-wrap"><table class="table">
        <thead><tr><th>Key</th><th>Purpose</th><th>Scope</th><th>Limits</th><th>Status</th><th>Last used</th><th class="right"></th></tr></thead>
        <tbody>${tokens.map((t) => `
          <tr>
            <td class="mono small">${esc(t.prefix)}</td>
            <td class="cell-main">${esc(t.name)}</td>
            <td class="small dim">${esc(scopeLabel(t.allowedModels))}</td>
            <td class="small dim">${t.rateLimitPerMinute}/min · ${money(t.monthlyBudgetUsd)}/mo</td>
            <td>${pill(t.status)}</td>
            <td class="small dim">${t.lastUsedAt ? relTime(t.lastUsedAt) : "never"}</td>
            <td class="right">${t.status === "ACTIVE" ? `<button class="btn btn-sm btn-danger" data-my-revoke="${esc(t.id)}" data-name="${esc(t.name)}">Revoke</button>` : ""}</td>
          </tr>`).join("")}</tbody>
      </table></div>` : emptyState("You do not have any keys yet. Create one to call the gateway.")}
    </section>
    <section class="card mt">
      <div class="card-head"><div><div class="card-title">Calling the gateway</div>
        <div class="card-caption">Replace the key with a secret from your password manager.</div></div></div>
      <div class="code-block">curl -s http://localhost:8080/gateway/v1/chat/completions \\
  -H "Authorization: Bearer kv_live_..." \\
  -H "Content-Type: application/json" \\
  -d '{"model":"mock-fast-1","messages":[{"role":"user","content":"Hello"}]}'</div>
    </section>`;

  $("#my-issue").addEventListener("click", () => openIssueKey([], state.models || [], true));
  $$("[data-my-revoke]").forEach((button) => button.addEventListener("click", () => {
    confirmModal({
      title: `Revoke ${button.dataset.name}`,
      message: "Applications using this key will start receiving 401 responses immediately.",
      confirmText: "Revoke key",
      danger: true,
      onSubmit: async (reason, showError) => {
        try {
          await api(`/api/me/tokens/${button.dataset.myRevoke}/revoke`, {
            method: "POST", body: { reason: reason || "Revoked by owner" },
          });
          toast("Key revoked.");
          route();
        } catch (err) { showError(err.message); }
      },
    });
  }));
}

/* ----------------------------------------------------------------- boot --- */

async function boot() {
  try {
    state.user = await api(API.me);
    await enterConsole();
  } catch (error) {
    if (error.status !== 401) {
      renderLogin("The console could not reach the gateway. Is the server running?");
    }
  }
}

boot();
