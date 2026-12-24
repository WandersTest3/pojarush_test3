import { ICONS, chrome, config, esc, hudCard, loadHuds, loadIndex, modCard, noMods, shownMods, t } from "./core.js";

chrome("home");
const app = document.getElementById("app");
const HUDS = 6;
const MODS = 8;

function shelf(title, href, body, all) {
  return `<section class="shelf"><div class="shelf-head"><h2 class="section-title">${esc(title)}</h2>${all ? `<a href="${href}">${esc(t("see_all"))}</a>` : ""}</div>${body}</section>`;
}

(async () => {
  app.querySelector("#heroTitle").textContent = t("home_title");
  app.querySelector("#heroLead").textContent = t("home_lead");
  app.querySelector("#heroActions").innerHTML = `<a class="btn primary" href="upload-hud.html">${ICONS.upload}${esc(t("uh_title"))}</a>
    <a class="btn" href="docs.html">${ICONS.book}${esc(t("docs_title"))}</a>`;
  const shelves = app.querySelector("#shelves");
  try {
    const [cfg, huds, index] = await Promise.all([config(), loadHuds(), loadIndex()]);
    huds.sort((a, b) => b.updated.localeCompare(a.updated));
    const mods = shownMods(index).sort((a, b) => b.updated.localeCompare(a.updated));
    shelves.innerHTML = shelf(t("kind_huds"), "huds.html", huds.length
      ? `<div class="results huds">${huds.slice(0, HUDS).map(h => hudCard(h, cfg.launchers)).join("")}</div>`
      : `<div class="empty">${esc(t("huds_none"))}</div>`, huds.length > HUDS)
      + shelf(t("kind_mods"), "mods.html", mods.length ? `<div class="results mods">${mods.slice(0, MODS).map(modCard).join("")}</div>` : noMods(), mods.length > MODS);
  } catch {
    shelves.innerHTML = `<div class="notice box error">${esc(t("loadError"))}</div>`;
  }
})();
