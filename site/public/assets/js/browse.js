import { ICONS, chrome, config, esc, fmtNumber, loadIndex, modCard, noMods, shownMods, t } from "./core.js";

const SORTS = ["relevance", "downloads", "newest", "updated", "name"];
const PER = 20;
const app = document.getElementById("app");
const params = new URLSearchParams(location.search);

const state = {
  q: params.get("q") || "",
  sort: SORTS.includes(params.get("sort")) ? params.get("sort") : "relevance",
  page: Math.max(1, Number(params.get("page")) || 1),
  cats: new Set((params.get("cat") || "").split(",").filter(Boolean)),
  side: params.get("side") || "",
  type: params.get("type") || "",
  game: params.get("game") || "",
  owner: params.get("owner") || "",
  filtersOpen: false
};

chrome("mods");
let mods = [];
let cfg;

function syncUrl() {
  const p = new URLSearchParams();
  if (state.q) p.set("q", state.q);
  if (state.sort !== "relevance") p.set("sort", state.sort);
  if (state.page > 1) p.set("page", state.page);
  if (state.cats.size) p.set("cat", [...state.cats].join(","));
  for (const k of ["side", "type", "game", "owner"]) if (state[k]) p.set(k, state[k]);
  history.replaceState(null, "", p.size ? `?${p}` : location.pathname);
}

function norm(s) {
  return String(s || "").toLowerCase().normalize("NFD").replace(/[̀-ͯ]/g, "");
}

function score(m, words) {
  if (!words.length) return 0;
  const name = norm(m.name + " " + m.localName);
  const rest = norm([m.summary, m.localSummary, m.id, ...(m.authors || []), ...(m.owners || []), ...m.cats.map(c => t(`cat_${c}`))].join(" "));
  let total = 0;
  for (const w of words) {
    if (name.startsWith(w)) total += 10;
    else if (name.includes(w)) total += 6;
    else if (rest.includes(w)) total += 2;
    else return -1;
  }
  return total;
}

function filtered() {
  const words = norm(state.q).split(/\s+/).filter(Boolean);
  const ownerName = state.owner.toLowerCase();
  let list = mods
    .map(m => ({ m, s: score(m, words) }))
    .filter(({ m, s }) => s >= 0
      && (!state.cats.size || m.cats.some(c => state.cats.has(c)))
      && (!state.side || m.side === state.side)
      && (!state.type || (state.type === "code") === m.code)
      && (!state.game || m.games.includes(state.game))
      && (!ownerName || m.owners.some(o => o.toLowerCase() === ownerName)));
  const by = {
    relevance: (a, b) => b.s - a.s || b.m.downloads - a.m.downloads || b.m.updated.localeCompare(a.m.updated),
    downloads: (a, b) => b.m.downloads - a.m.downloads,
    newest: (a, b) => b.m.created.localeCompare(a.m.created),
    updated: (a, b) => b.m.updated.localeCompare(a.m.updated),
    name: (a, b) => a.m.localName.localeCompare(b.m.localName, document.documentElement.lang)
  }[state.sort];
  return list.sort(by).map(x => x.m);
}

function pager(pages) {
  if (pages <= 1) return "";
  const p = state.page;
  const nums = new Set([1, pages, p, p - 1, p + 1].filter(n => n >= 1 && n <= pages));
  const sorted = [...nums].sort((a, b) => a - b);
  let html = `<button data-page="${p - 1}" aria-label="${esc(t("prev"))}"${p === 1 ? " disabled" : ""}>${ICONS.left}</button>`;
  let prev = 0;
  for (const n of sorted) {
    if (n - prev > 1) html += `<span class="gap">…</span>`;
    html += `<button data-page="${n}" aria-label="${esc(t("page", { n }))}"${n === p ? ' aria-current="page"' : ""}>${n}</button>`;
    prev = n;
  }
  html += `<button data-page="${p + 1}" aria-label="${esc(t("next"))}"${p === pages ? " disabled" : ""}>${ICONS.right}</button>`;
  return `<nav class="pager" aria-label="Pages">${html}</nav>`;
}

function filterPanel() {
  const games = [...new Set(mods.flatMap(m => m.games))].sort((a, b) => b.localeCompare(a, undefined, { numeric: true }));
  const chip = (group, value, label, on) =>
    `<button type="button" class="chip" data-group="${group}" data-value="${esc(value)}" aria-pressed="${on}">${esc(label)}</button>`;
  return `<div class="filters" id="filters"${state.filtersOpen ? "" : " hidden"}>
    <div><h3>${esc(t("categories"))}</h3><div class="chips">${cfg.categories.map(c => chip("cat", c, t(`cat_${c}`), state.cats.has(c))).join("")}</div></div>
    <div><h3>${esc(t("environment"))}</h3><div class="chips">${["client", "server", "both"].map(s => chip("side", s, t(`side_${s}`), state.side === s)).join("")}</div></div>
    <div><h3>${esc(t("type"))}</h3><div class="chips">${["content", "code"].map(s => chip("type", s, t(`type_${s}`), state.type === s)).join("")}</div></div>
    ${games.length ? `<div><h3>${esc(t("minecraft"))}</h3><div class="chips">${games.map(g => chip("game", g, g, state.game === g)).join("")}</div></div>` : ""}
    <div class="filters-foot"><span id="count"></span><button type="button" class="link-btn" data-a="clear">${esc(t("clearFilters"))}</button></div>
  </div>`;
}

function activeFilters() {
  return state.cats.size + (state.side ? 1 : 0) + (state.type ? 1 : 0) + (state.game ? 1 : 0);
}

function renderShell() {
  app.innerHTML = `
    <div class="page-head"><h1 class="page-title">${esc(t("kind_mods"))}</h1></div>
    <label class="field">${ICONS.search}<input id="q" type="search" placeholder="${esc(t("search"))}" aria-label="${esc(t("search"))}" value="${esc(state.q)}" autocomplete="off"></label>
    <div class="controls">
      <label class="pill sort"><span class="k">${esc(t("sortBy"))}</span> <span id="sortLabel"></span>${ICONS.chevron}
        <select id="sort" aria-label="${esc(t("sortBy"))}">${SORTS.map(s => `<option value="${s}">${esc(t(`sort_${s}`))}</option>`).join("")}</select></label>
      <button type="button" class="pill" id="filterBtn" aria-expanded="${state.filtersOpen}" aria-controls="filters"></button>
    </div>
    ${filterPanel()}
    <div id="results" class="results mods" aria-live="polite"></div>
    <div id="pager"></div>`;

  const q = app.querySelector("#q");
  let timer;
  q.addEventListener("input", () => {
    clearTimeout(timer);
    timer = setTimeout(() => { state.q = q.value; state.page = 1; update(); }, 150);
  });
  const sort = app.querySelector("#sort");
  sort.value = state.sort;
  sort.onchange = () => { state.sort = sort.value; state.page = 1; update(); };
  app.querySelector("#filterBtn").onclick = e => {
    state.filtersOpen = !state.filtersOpen;
    e.currentTarget.setAttribute("aria-expanded", state.filtersOpen);
    app.querySelector("#filters").hidden = !state.filtersOpen;
  };
  app.querySelector("#filters").addEventListener("click", e => {
    const b = e.target.closest("button");
    if (!b) return;
    if (b.dataset.a === "clear") {
      state.cats.clear();
      state.side = state.type = state.game = "";
      app.querySelectorAll("#filters .chip").forEach(c => c.setAttribute("aria-pressed", "false"));
    } else {
      const { group, value } = b.dataset;
      if (group === "cat") {
        state.cats.has(value) ? state.cats.delete(value) : state.cats.add(value);
        b.setAttribute("aria-pressed", state.cats.has(value));
      } else {
        state[group] = state[group] === value ? "" : value;
        app.querySelectorAll(`#filters .chip[data-group="${group}"]`).forEach(c => c.setAttribute("aria-pressed", c.dataset.value === state[group]));
      }
    }
    state.page = 1;
    update();
  });
  app.querySelector("#pager").addEventListener("click", e => {
    const b = e.target.closest("button");
    if (!b || b.disabled) return;
    state.page = Number(b.dataset.page);
    update();
    window.scrollTo(0, 0);
  });
  if (params.get("focus")) q.focus();
}

function update() {
  const list = filtered();
  const pages = Math.max(1, Math.ceil(list.length / PER));
  state.page = Math.min(state.page, pages);
  app.querySelector("#sortLabel").textContent = t(`sort_${state.sort}`);
  const n = activeFilters();
  const fb = app.querySelector("#filterBtn");
  fb.textContent = `${t("filter").replace(/\.+$/, "")}${n ? ` (${n})` : ""}`;
  fb.classList.toggle("on", n > 0);
  app.querySelector("#count").textContent = list.length === 1 ? t("result") : t("results", { n: fmtNumber(list.length) });
  app.querySelector("#results").innerHTML = list.slice((state.page - 1) * PER, state.page * PER).map(modCard).join("")
    || `<div class="empty">${esc(t("noResults"))}</div>`;
  app.querySelector("#pager").innerHTML = pager(pages);
  syncUrl();
}

(async () => {
  try {
    cfg = await config();
    mods = shownMods(await loadIndex());
  } catch {
    app.innerHTML = `<div class="notice box error">${esc(t("loadError"))}</div>`;
    return;
  }
  if (!mods.length) {
    app.innerHTML = `<div class="page-head"><h1 class="page-title">${esc(t("kind_mods"))}</h1></div>${noMods()}`;
    return;
  }
  renderShell();
  update();
})();
