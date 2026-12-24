import { ICONS, chrome, config, esc, hudCard, loadHuds, t } from "./core.js";

chrome("huds");
const app = document.getElementById("app");
const params = new URLSearchParams(location.search);
const SORTS = ["newest", "updated", "name"];
const state = {
  q: params.get("q") || "",
  sort: SORTS.includes(params.get("sort")) ? params.get("sort") : "newest",
  owner: params.get("owner") || ""
};
let huds = [];
let launchers = [];

function norm(s) {
  return String(s || "").toLowerCase().normalize("NFD").replace(/[̀-ͯ]/g, "");
}

function filtered() {
  const words = norm(state.q).split(/\s+/).filter(Boolean);
  const owner = state.owner.toLowerCase();
  const list = huds.filter(h => {
    const hay = norm([h.name, h.summary, h.id, ...h.owners].join(" "));
    return words.every(w => hay.includes(w)) && (!owner || h.owners.some(o => o.toLowerCase() === owner));
  });
  const by = {
    newest: (a, b) => b.created.localeCompare(a.created),
    updated: (a, b) => b.updated.localeCompare(a.updated),
    name: (a, b) => a.name.localeCompare(b.name, document.documentElement.lang)
  }[state.sort];
  return list.sort(by);
}

function update() {
  const list = filtered();
  const results = app.querySelector("#results");
  results.innerHTML = !huds.length
    ? `<div class="empty">${esc(t("huds_none"))}<p><a class="btn primary" href="upload-hud.html">${esc(t("uh_title"))}</a></p></div>`
    : list.length ? list.map(h => hudCard(h, launchers)).join("") : `<div class="empty">${esc(t("huds_noResults"))}</div>`;
  app.querySelector("#sortLabel").textContent = t(`huds_sort_${state.sort}`);
  const p = new URLSearchParams();
  if (state.q) p.set("q", state.q);
  if (state.sort !== "newest") p.set("sort", state.sort);
  if (state.owner) p.set("owner", state.owner);
  history.replaceState(null, "", p.size ? `?${p}` : location.pathname);
}

(async () => {
  try {
    launchers = (await config()).launchers || [];
    huds = await loadHuds();
  } catch {
    app.innerHTML = `<div class="notice box error">${esc(t("loadError"))}</div>`;
    return;
  }
  app.innerHTML = `
    <div class="page-head"><h1 class="page-title">${esc(t("huds_title"))}</h1></div>
    <label class="field">${ICONS.search}<input id="q" type="search" placeholder="${esc(t("huds_search"))}" aria-label="${esc(t("huds_search"))}" value="${esc(state.q)}" autocomplete="off"></label>
    <div class="controls">
      <label class="pill sort"><span class="k">${esc(t("sortBy"))}</span> <span id="sortLabel"></span>${ICONS.chevron}
        <select id="sort" aria-label="${esc(t("sortBy"))}">${SORTS.map(s => `<option value="${s}">${esc(t(`huds_sort_${s}`))}</option>`).join("")}</select></label>
    </div>
    <div id="results" class="results huds" aria-live="polite"></div>`;
  const q = app.querySelector("#q");
  let timer;
  q.addEventListener("input", () => { clearTimeout(timer); timer = setTimeout(() => { state.q = q.value; update(); }, 150); });
  const sort = app.querySelector("#sort");
  sort.value = state.sort;
  sort.onchange = () => { state.sort = sort.value; update(); };
  if (params.get("focus")) q.focus();
  update();
})();
