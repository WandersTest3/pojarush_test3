import { LANGS, STRINGS } from "./i18n.js";
import { dock, isGone } from "./jobs.js";

function store(kind) {
  try {
    const s = window[kind];
    const k = "__pm";
    s.setItem(k, k);
    s.removeItem(k);
    return s;
  } catch {
    const mem = new Map();
    return { getItem: k => mem.get(k) ?? null, setItem: (k, v) => mem.set(k, String(v)), removeItem: k => mem.delete(k) };
  }
}
export const local = store("localStorage");
export const session = store("sessionStorage");

function detectLang() {
  const saved = local.getItem("pm_lang");
  if (saved && STRINGS[saved]) return saved;
  for (const raw of navigator.languages?.length ? navigator.languages : [navigator.language || "en"]) {
    const nav = raw.toLowerCase();
    if (nav === "pt-pt") return "pt_pt";
    if (nav.startsWith("pt")) return "pt_br";
    if (nav.startsWith("zh")) return "zh_cn";
    const base = nav.split("-")[0];
    if (base === "en") return "en";
    if (STRINGS[base]) return base;
  }
  return "en";
}
export const lang = detectLang();
document.documentElement.lang = LANGS[lang].tag;

export function t(key, vars = {}) {
  const s = STRINGS[lang][key] ?? STRINGS.en[key] ?? key;
  return s.replace(/\{(\w+)\}/g, (_, k) => (k in vars ? vars[k] : `{${k}}`));
}

export function fmtNumber(n) {
  return new Intl.NumberFormat(document.documentElement.lang, { notation: n >= 10000 ? "compact" : "standard", maximumFractionDigits: 1 }).format(n);
}

export function fmtSize(bytes) {
  return bytes >= 1048576 ? t("sizeMiB", { n: (bytes / 1048576).toFixed(2) }) : t("sizeKiB", { n: Math.max(1, Math.round(bytes / 1024)) });
}

export function fmtDate(iso) {
  return new Intl.DateTimeFormat(document.documentElement.lang, { dateStyle: "medium" }).format(new Date(iso));
}

export function fmtAgo(iso) {
  const diff = (new Date(iso).getTime() - Date.now()) / 1000;
  const rtf = new Intl.RelativeTimeFormat(document.documentElement.lang, { numeric: "auto" });
  const units = [["year", 31536000], ["month", 2592000], ["week", 604800], ["day", 86400], ["hour", 3600], ["minute", 60]];
  for (const [unit, sec] of units) {
    if (Math.abs(diff) >= sec) return rtf.format(Math.round(diff / sec), unit);
  }
  return rtf.format(0, "minute");
}

export function esc(s) {
  return String(s ?? "").replace(/[&<>"']/g, c => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" })[c]);
}

export function safeUrl(u) {
  return typeof u === "string" && /^https:\/\/[^\s<>"']+$/.test(u) ? u : null;
}

export const ICONS = {
  search: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round"><circle cx="11" cy="11" r="7"/><path d="m20 20-3.5-3.5"/></svg>',
  chevron: '<svg class="chev" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.4" stroke-linecap="round" stroke-linejoin="round"><path d="m6 9 6 6 6-6"/></svg>',
  left: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.4" stroke-linecap="round" stroke-linejoin="round"><path d="m15 6-6 6 6 6"/></svg>',
  right: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.4" stroke-linecap="round" stroke-linejoin="round"><path d="m9 6 6 6-6 6"/></svg>',
  grid: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2"><rect x="4" y="4" width="7" height="7" rx="1.5"/><rect x="13" y="4" width="7" height="7" rx="1.5"/><rect x="4" y="13" width="7" height="7" rx="1.5"/><rect x="13" y="13" width="7" height="7" rx="1.5"/></svg>',
  list: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round"><path d="M9 6h11M9 12h11M9 18h11"/><circle cx="4.5" cy="6" r="1"/><circle cx="4.5" cy="12" r="1"/><circle cx="4.5" cy="18" r="1"/></svg>',
  globe: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2"><circle cx="12" cy="12" r="9"/><path d="M3 12h18M12 3c2.5 2.7 3.8 5.7 3.8 9s-1.3 6.3-3.8 9c-2.5-2.7-3.8-5.7-3.8-9S9.5 5.7 12 3z"/></svg>',
  monitor: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round"><rect x="3" y="4" width="18" height="12" rx="2"/><path d="M8 20h8M12 16v4"/></svg>',
  server: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round"><rect x="3" y="4" width="18" height="7" rx="2"/><rect x="3" y="13" width="18" height="7" rx="2"/><path d="M7 7.5h.01M7 16.5h.01"/></svg>',
  cube: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linejoin="round"><path d="M12 3 20 7.5v9L12 21l-8-4.5v-9z"/><path d="m4 7.5 8 4.5 8-4.5M12 12v9"/></svg>',
  code: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="m8 7-5 5 5 5M16 7l5 5-5 5"/></svg>',
  download: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M12 4v11m0 0-4.5-4.5M12 15l4.5-4.5M5 20h14"/></svg>',
  clock: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round"><circle cx="12" cy="12" r="9"/><path d="M12 7v5l3 2"/></svg>',
  home: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linejoin="round"><path d="M4 10.5 12 4l8 6.5V20h-5v-6H9v6H4z"/></svg>',
  plus: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.4" stroke-linecap="round"><path d="M12 5v14M5 12h14"/></svg>',
  folder: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linejoin="round"><path d="M3 6.5A1.5 1.5 0 0 1 4.5 5H9l2 2.5h8.5A1.5 1.5 0 0 1 21 9v9.5a1.5 1.5 0 0 1-1.5 1.5h-15A1.5 1.5 0 0 1 3 18.5z"/></svg>',
  user: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round"><circle cx="12" cy="8" r="4"/><path d="M4 21c1.2-4 4.2-6 8-6s6.8 2 8 6"/></svg>',
  upload: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M12 16V5m0 0L7.5 9.5M12 5l4.5 4.5M5 20h14"/></svg>',
  heart: '<svg viewBox="0 0 24 24" fill="currentColor"><path d="M12 21.35l-1.45-1.32C5.4 15.36 2 12.28 2 8.5 2 5.42 4.42 3 7.5 3c1.74 0 3.41.81 4.5 2.09C13.09 3.81 14.76 3 16.5 3 19.58 3 22 5.42 22 8.5c0 3.78-3.4 6.86-8.55 11.54L12 21.35z"/></svg>',
  heartOutline: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linejoin="round"><path d="M12 20.5l-1.1-1C5.9 15.1 3 12.4 3 8.9 3 6.2 5.1 4 7.8 4c1.7 0 3.3.8 4.2 2.1C12.9 4.8 14.5 4 16.2 4 18.9 4 21 6.2 21 8.9c0 3.5-2.9 6.2-7.9 10.6l-1.1 1z"/></svg>',
  star: '<svg viewBox="0 0 24 24" fill="currentColor" stroke="currentColor" stroke-width="1.6" stroke-linejoin="round"><path d="m12 3.5 2.6 5.4 5.9.8-4.3 4.1 1 5.9L12 16.9l-5.2 2.8 1-5.9-4.3-4.1 5.9-.8z"/></svg>',
  starOutline: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linejoin="round"><path d="m12 3.5 2.6 5.4 5.9.8-4.3 4.1 1 5.9L12 16.9l-5.2 2.8 1-5.9-4.3-4.1 5.9-.8z"/></svg>',
  close: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.4" stroke-linecap="round"><path d="M6 6l12 12M18 6 6 18"/></svg>',
  dots: '<svg viewBox="0 0 24 24" fill="currentColor"><circle cx="12" cy="5" r="2"/><circle cx="12" cy="12" r="2"/><circle cx="12" cy="19" r="2"/></svg>',
  edit: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M4 20h4L19 9a2.8 2.8 0 0 0-4-4L4 16z"/><path d="m13.5 6.5 4 4"/></svg>',
  link: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M10 14a4 4 0 0 0 5.7 0l3-3a4 4 0 0 0-5.7-5.7l-1 1"/><path d="M14 10a4 4 0 0 0-5.7 0l-3 3A4 4 0 0 0 11 18.7l1-1"/></svg>',
  flag: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M5 21V4m0 0h11l-2 4 2 4H5"/></svg>',
  book: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M4 5.5A1.5 1.5 0 0 1 5.5 4H20v14H5.5A1.5 1.5 0 0 0 4 19.5z"/><path d="M4 19.5A1.5 1.5 0 0 0 5.5 21H20v-3M9 8h6"/></svg>',
  external: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M14 4h6v6M20 4l-9 9M18 14v5a1 1 0 0 1-1 1H5a1 1 0 0 1-1-1V7a1 1 0 0 1 1-1h5"/></svg>',
  image: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><rect x="3" y="4" width="18" height="16" rx="2.5"/><circle cx="9" cy="10" r="1.7"/><path d="m4 18 5-5 4 4 3-3 4 4"/></svg>',
  hud: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><rect x="2" y="5" width="20" height="14" rx="2"/><circle cx="8" cy="13.5" r="2.4"/><path d="M16 14.5h.01M18.5 11.5h.01M8 8.5h.01" stroke-width="2.6"/></svg>'
};

let configPromise;
export function config() {
  configPromise ??= fetch("config.json", { cache: "no-cache" }).then(r => r.json());
  return configPromise;
}

const cached = {};
function loadJson(name) {
  cached[name] ??= fetch(name, { cache: "no-cache" }).then(r => {
    if (!r.ok) throw new Error(String(r.status));
    return r.json();
  });
  return cached[name];
}

export async function loadIndex() {
  const index = await loadJson("index.json");
  const projects = (index.projects || []).filter(p => !isGone("mod", p.id, p.site?.edited || p.site?.updated || 0));
  return { ...index, projects };
}

export async function loadHuds() {
  const { huds } = await loadJson("huds.json");
  return (huds || []).filter(h => !isGone("hud", h.id, h.updated));
}

export function shownMods(index) {
  const revoked = new Set((index.revoked || []).filter(r => !r.sha256).map(r => r.id));
  return index.projects.filter(p => p.kind === "mod" && p.versions?.length && !revoked.has(p.id)).map(prepareMod);
}

export function kindSwitch(active) {
  return `<div class="seg" role="tablist">
    <a role="tab" href="upload.html" aria-selected="${active === "mod"}">${esc(t("kind_mod"))}</a>
    <a role="tab" href="upload-hud.html" aria-selected="${active === "hud"}">${esc(t("kind_hud"))}</a></div>`;
}

export function localized(p) {
  const tr = p.site?.translations || {};
  const pick = tr[lang] || (lang.startsWith("pt_") ? tr.pt_br : null);
  return { name: pick?.name || p.name, summary: pick?.summary || p.summary };
}

export function author(p) {
  return p.authors?.[0] || p.owners?.[0] || "";
}

export function iconUrl(p) {
  return p.site?.icon_file || "assets/img/icon-default.svg";
}

export function creator(p) {
  return p.owners?.[0] || p.authors?.[0] || "";
}

export function avatarUrl(login, size = 96) {
  return `https://github.com/${encodeURIComponent(login)}.png?size=${size}`;
}

export function profileHref(login) {
  return `user.html?u=${encodeURIComponent(login)}`;
}

export function fmtMonth(iso) {
  return new Intl.DateTimeFormat(document.documentElement.lang, { month: "short", year: "numeric" }).format(new Date(iso));
}

export function prepareMod(p) {
  const l = localized(p);
  const updated = p.site?.updated || `${p.versions[0]?.published}T00:00:00Z`;
  return {
    id: p.id,
    name: p.name,
    summary: p.summary,
    localName: l.name,
    localSummary: l.summary,
    authors: p.authors || [],
    owners: p.owners || [],
    creator: creator(p),
    icon: iconUrl(p),
    banner: p.site?.banner || null,
    cats: p.site?.categories || [],
    side: p.versions[0]?.side || "client",
    code: Boolean(p.site?.code),
    games: [...new Set(p.versions.map(v => v.game).filter(Boolean))],
    downloads: p.downloads || 0,
    created: p.site?.created || updated,
    updated
  };
}

export function byline(who) {
  return who ? `<span class="who"><img class="mini-avatar" src="${esc(avatarUrl(who, 48))}" alt="" loading="lazy">${esc(who)}</span>` : "";
}

export function modCard(m) {
  return `<a class="mod-row" href="mod.html?id=${encodeURIComponent(m.id)}">
    ${m.banner ? `<img class="mod-banner" src="${esc(m.banner)}" alt="" loading="lazy">` : ""}
    <img class="mod-icon" src="${esc(m.icon)}" alt="" loading="lazy">
    <div class="mod-text">
      <h2 class="card-title">${esc(m.localName)}</h2>
      <p class="card-summary">${esc(m.localSummary)}</p>
      <div class="card-stats">${byline(m.creator)}
        <span class="stat">${ICONS.download}${esc(fmtNumber(m.downloads))}</span>
        <span class="stat">${ICONS.clock}${esc(fmtAgo(m.updated))}</span></div>
      <div class="chips">${typeTag(m.code)}${sideTag(m.side)}${m.cats.map(c => `<span class="tag">${esc(t(`cat_${c}`))}</span>`).join("")}</div>
    </div>
  </a>`;
}

export function noMods() {
  return `<div class="empty invite"><p>${esc(t("noMods"))}</p><div class="mod-actions">
    <a class="btn primary" href="upload.html">${ICONS.upload}${esc(t("nav_upload"))}</a>
    <a class="btn" href="docs.html">${ICONS.book}${esc(t("docs_title"))}</a></div></div>`;
}

export function hudCard(h, launchers) {
  const icons = (h.launchers || []).map(id => launchers.find(l => l.id === id)).filter(Boolean)
    .map(l => `<img class="l-icon" src="${esc(l.icon)}" alt="${esc(l.name)}" title="${esc(l.name)}" loading="lazy">`).join("");
  return `<a class="hud-card" href="hud.html?id=${encodeURIComponent(h.id)}">
    <span class="screen"><img src="${esc(h.thumb)}" alt="" loading="lazy"></span>
    <span class="hud-text"><h2 class="card-title">${esc(h.name)}</h2><span class="l-row">${icons}</span></span>
    <span class="card-stats">${byline(creator(h))}<span class="stat">${ICONS.download}${esc(fmtNumber(h.downloads || 0))}</span><span class="stat">${ICONS.clock}${esc(fmtAgo(h.updated))}</span></span>
  </a>`;
}

export const auth = {
  get token() { return local.getItem("pm_token"); },
  get user() {
    try { return JSON.parse(local.getItem("pm_user") || "null"); } catch { return null; }
  },
  save(token, user) {
    local.setItem("pm_token", token);
    local.setItem("pm_user", JSON.stringify(user));
  },
  clear() {
    local.removeItem("pm_token");
    local.removeItem("pm_user");
  },
  async enabled() {
    const c = await config();
    return Boolean(c.oauthClientId && c.authWorker);
  },
  async login(returnTo = location.pathname + location.search) {
    const c = await config();
    const state = crypto.getRandomValues(new Uint32Array(4)).join("-");
    session.setItem("pm_state", state);
    session.setItem("pm_return", returnTo);
    const params = new URLSearchParams({
      client_id: c.oauthClientId,
      redirect_uri: c.oauthRedirect,
      scope: "public_repo",
      state,
      allow_signup: "true"
    });
    location.href = `https://github.com/login/oauth/authorize?${params}`;
  }
};

export async function gh(path, opts = {}) {
  const headers = { Accept: "application/vnd.github+json", "X-GitHub-Api-Version": "2022-11-28", ...(opts.headers || {}) };
  if (auth.token) headers.Authorization = `Bearer ${auth.token}`;
  if (opts.body && typeof opts.body !== "string") {
    headers["Content-Type"] = "application/json";
    opts = { ...opts, body: JSON.stringify(opts.body) };
  }
  const r = await fetch(`https://api.github.com${path}`, { cache: "no-store", ...opts, headers });
  if (r.status === 401) {
    auth.clear();
  }
  const text = await r.text();
  const data = text ? JSON.parse(text) : null;
  if (!r.ok) {
    const err = new Error(data?.message || `GitHub ${r.status}`);
    err.status = r.status;
    err.data = data;
    throw err;
  }
  return data;
}

export function sheet(html) {
  const back = document.createElement("div");
  back.className = "sheet-back";
  back.innerHTML = `<div class="sheet" role="dialog" aria-modal="true">${html}</div>`;
  const close = () => back.remove();
  back.addEventListener("click", e => { if (e.target === back) close(); });
  document.addEventListener("keydown", function onKey(e) {
    if (e.key === "Escape") { close(); document.removeEventListener("keydown", onKey); }
  });
  document.body.append(back);
  back.querySelector("button, a")?.focus();
  return { el: back, close };
}

export async function accountSheet() {
  const user = auth.user;
  if (user) {
    const s = sheet(`<h2>${esc(t("signedAs", { login: user.login }))}</h2>
      <button class="btn" data-a="logout">${esc(t("logout"))}</button>
      <button class="btn" data-a="close">${esc(t("close"))}</button>`);
    s.el.querySelector('[data-a="logout"]').onclick = () => { auth.clear(); location.reload(); };
    s.el.querySelector('[data-a="close"]').onclick = s.close;
    return;
  }
  const on = await auth.enabled();
  const s = sheet(`<h2>${esc(t("nav_account"))}</h2>
    <p>${esc(on ? t("loginWhy") : t("loginOff"))}</p>
    ${on ? `<button class="btn primary" data-a="login">${esc(t("login"))}</button>` : ""}
    <button class="btn" data-a="close">${esc(t("close"))}</button>`);
  s.el.querySelector('[data-a="login"]')?.addEventListener("click", () => auth.login());
  s.el.querySelector('[data-a="close"]').onclick = s.close;
}

export function chrome(active) {
  const user = auth.user;
  const link = (key, href, icon, label, cls = "") =>
    `<a href="${esc(href)}" data-nav="${key}"${cls ? ` class="${cls}"` : ""}${key === active ? ' aria-current="page"' : ""}>${icon}<span>${esc(label)}</span></a>`;
  const hudPage = /(?:^|\/)(?:huds?|upload-hud)\.html$/.test(location.pathname);

  const top = document.createElement("header");
  top.className = "topbar";
  top.innerHTML = `<a class="brand" href="./"><img src="assets/img/icon.png" alt="" width="36" height="36">Pojarush Mods</a>
    <nav class="nav" aria-label="Pojarush Mods">
      ${link("home", "./", ICONS.home, t("nav_home"))}
      ${link("huds", "huds.html", ICONS.hud, t("kind_huds"))}
      ${link("upload", hudPage ? "upload-hud.html" : "upload.html", ICONS.plus, t("nav_send"), "add")}
      ${link("mods", "mods.html", ICONS.cube, t("kind_mods"))}
      ${link("profile", user ? profileHref(user.login) : "#", user?.avatar_url ? `<img class="avatar" src="${esc(user.avatar_url)}" alt="">` : ICONS.user, t("nav_account"))}
    </nav>
    <div class="top-actions">
      <a class="top-btn" href="docs.html" aria-label="${esc(t("nav_docs"))}">${ICONS.book}<span>${esc(t("nav_docs"))}</span></a>
      <label class="top-btn" title="${esc(LANGS[lang].name)}">${ICONS.globe}<select aria-label="Language">${Object.entries(LANGS)
        .map(([k, v]) => `<option value="${k}"${k === lang ? " selected" : ""}>${esc(v.name)}</option>`).join("")}</select></label>
    </div>`;
  top.querySelector("select").onchange = e => { local.setItem("pm_lang", e.target.value); location.reload(); };
  if (!user) top.querySelector('[data-nav="profile"]').addEventListener("click", e => { e.preventDefault(); accountSheet(); });
  document.body.prepend(top);

  const foot = document.createElement("footer");
  foot.className = "footer";
  foot.innerHTML = `<p>${esc(t("footer_report"))} <a data-a="discord" href="#" rel="noopener" target="_blank">${esc(t("footer_discord"))}</a></p>
    <p>${esc(t("footer"))} ${esc(t("footer_mojang"))}</p>
    <p>${esc(t("footer_rights"))}</p>`;
  document.querySelector("main").after(foot);
  config().then(c => {
    const a = foot.querySelector('[data-a="discord"]');
    if (safeUrl(c.discord)) a.href = c.discord;
    else a.hidden = true;
  }).catch(() => {});
  dock();
}

export function lightbox(src) {
  const back = document.createElement("div");
  back.className = "lightbox";
  back.innerHTML = `<button type="button" aria-label="${esc(t("close"))}">${ICONS.close}</button><img src="${esc(src)}" alt="">`;
  const close = () => { back.remove(); document.removeEventListener("keydown", onKey); };
  const onKey = e => { if (e.key === "Escape") close(); };
  back.addEventListener("click", close);
  document.addEventListener("keydown", onKey);
  document.body.append(back);
  back.querySelector("button").focus();
}

function inline(s) {
  let out = "";
  const re = /(`+)([\s\S]*?)\1|!\[([^\]]*)\]\(([^)\s]+)\)|\[([^\]]+)\]\(([^)\s]+)\)|\*\*([^*]+)\*\*|(?<![A-Za-z0-9])__([^_]+)__(?![A-Za-z0-9])|\*([^*\s][^*]*)\*|(?<![A-Za-z0-9])_([^_\s][^_]*)_(?![A-Za-z0-9])/g;
  let last = 0;
  let m;
  while ((m = re.exec(s))) {
    out += esc(s.slice(last, m.index));
    if (m[1]) out += `<code>${esc(m[2])}</code>`;
    else if (m[4] !== undefined) {
      const u = safeUrl(m[4]);
      out += u ? `<img src="${esc(u)}" alt="${esc(m[3])}" loading="lazy">` : esc(m[0]);
    } else if (m[6] !== undefined) {
      const u = safeUrl(m[6]);
      out += u ? `<a href="${esc(u)}" rel="nofollow noopener" target="_blank">${inline(m[5])}</a>` : esc(m[0]);
    } else if (m[7] || m[8]) out += `<strong>${inline(m[7] || m[8])}</strong>`;
    else out += `<em>${inline(m[9] || m[10])}</em>`;
    last = re.lastIndex;
  }
  return out + esc(s.slice(last));
}

function tableCells(line) {
  const text = line.trim().replace(/^\|/, "").replace(/(^|[^\\])\|$/, "$1");
  const out = [];
  let cur = "";
  let tick = false;
  for (let k = 0; k < text.length; k++) {
    const ch = text[k];
    if (ch === "\\" && text[k + 1] === "|") { cur += "|"; k++; continue; }
    if (ch === "`") tick = !tick;
    if (ch === "|" && !tick) { out.push(cur.trim()); cur = ""; continue; }
    cur += ch;
  }
  out.push(cur.trim());
  return out;
}

const LIST_MARK = /^(\s*)([-*+]|\d+[.)])\s+(.*)$/;

function listHtml(lines) {
  const first = LIST_MARK.exec(lines[0]);
  const base = first[1].length;
  const ordered = /\d/.test(first[2]);
  const items = [];
  for (const line of lines) {
    const m = LIST_MARK.exec(line);
    if (m && m[1].length <= base) items.push({ text: m[3], rest: [] });
    else items[items.length - 1].rest.push(line);
  }
  const body = items.map(it => {
    const text = [it.text];
    const extra = [];
    let k = 0;
    while (k < it.rest.length && !LIST_MARK.test(it.rest[k]) && !/^\s+```/.test(it.rest[k])) text.push(it.rest[k++].trim());
    while (k < it.rest.length) {
      const l = it.rest[k];
      if (/^\s+```/.test(l)) {
        const indent = l.length - l.trimStart().length;
        const code = [];
        k++;
        while (k < it.rest.length && !/^\s+```/.test(it.rest[k])) code.push(it.rest[k++].slice(indent));
        k++;
        extra.push(`<pre><code>${esc(code.join("\n"))}</code></pre>`);
      } else if (LIST_MARK.test(l)) {
        const sub = [];
        while (k < it.rest.length && !/^\s+```/.test(it.rest[k])) sub.push(it.rest[k++]);
        extra.push(listHtml(sub));
      } else k++;
    }
    return `<li>${inline(text.join(" "))}${extra.join("")}</li>`;
  }).join("");
  return ordered ? `<ol>${body}</ol>` : `<ul>${body}</ul>`;
}

export function markdown(src, opts = {}) {
  const lines = String(src || "").replace(/\r\n?/g, "\n").split("\n");
  const html = [];
  let i = 0;
  while (i < lines.length) {
    const line = lines[i];
    if (/^```/.test(line)) {
      const buf = [];
      i++;
      while (i < lines.length && !/^```/.test(lines[i])) buf.push(lines[i++]);
      i++;
      html.push(`<pre><code>${esc(buf.join("\n"))}</code></pre>`);
      continue;
    }
    const h = /^(#{1,4})\s+(.*)$/.exec(line);
    if (h) { const n = Math.min(h[1].length + 1, 4); html.push(`<h${n}>${inline(h[2])}</h${n}>`); i++; continue; }
    if (/^(\*\s*\*\s*\*|-\s*-\s*-|_\s*_\s*_)[\s*_-]*$/.test(line)) { html.push("<hr>"); i++; continue; }
    if (/^>\s?/.test(line)) {
      const buf = [];
      while (i < lines.length && /^>\s?/.test(lines[i])) buf.push(lines[i++].replace(/^>\s?/, ""));
      html.push(`<blockquote>${markdown(buf.join("\n"), opts)}</blockquote>`);
      continue;
    }
    if (LIST_MARK.test(line)) {
      const block = [];
      let fence = false;
      while (i < lines.length) {
        const l = lines[i];
        if (/^\s+```/.test(l)) fence = !fence;
        else if (!fence && !(l.trim() && (LIST_MARK.test(l) || /^\s+\S/.test(l)))) break;
        block.push(lines[i++]);
      }
      html.push(listHtml(block));
      continue;
    }
    if (/^\s*\|/.test(line) && i + 1 < lines.length && /^\s*\|?\s*:?-{2,}:?\s*(\|\s*:?-{2,}:?\s*)*\|?\s*$/.test(lines[i + 1])) {
      const head = tableCells(line);
      i += 2;
      const rows = [];
      while (i < lines.length && /^\s*\|/.test(lines[i])) rows.push(tableCells(lines[i++]));
      const th = head.map(c => `<th>${inline(c)}</th>`).join("");
      const body = rows.map(r => `<tr>${r.map(c => `<td>${inline(c)}</td>`).join("")}</tr>`).join("");
      html.push(`<div class="table-wrap"><table><thead><tr>${th}</tr></thead><tbody>${body}</tbody></table></div>`);
      continue;
    }
    if (!line.trim()) { i++; continue; }
    const buf = [];
    while (i < lines.length && lines[i].trim() && !/^(```|#{1,4}\s|>|\|\s*|\s*[-*+]\s+|\s*\d+[.)]\s+)/.test(lines[i])) buf.push(lines[i++]);
    if (!buf.length) buf.push(lines[i++]);
    html.push(`<p>${opts.wrap ? inline(buf.join(" ")) : buf.map(inline).join("<br>")}</p>`);
  }
  return html.join("\n");
}

export function sideTag(side) {
  const s = side || "client";
  const icon = s === "server" ? ICONS.server : s === "both" ? ICONS.globe : ICONS.monitor;
  return `<span class="tag">${icon}${esc(t(`side_${s}`))}</span>`;
}

export function typeTag(code) {
  return code
    ? `<span class="tag code">${ICONS.code}${esc(t("type_code"))}</span>`
    : `<span class="tag content">${ICONS.cube}${esc(t("type_content"))}</span>`;
}
