import { ICONS, auth, avatarUrl, chrome, config, esc, fmtMonth, fmtNumber, gh, hudCard, loadHuds, loadIndex, modCard, session, shownMods, t } from "./core.js";

const app = document.getElementById("app");
const login = new URLSearchParams(location.search).get("u") || "";
chrome(auth.user?.login?.toLowerCase() === login.toLowerCase() ? "profile" : "");

async function profile(name) {
  const key = `pm_u_${name.toLowerCase()}`;
  try {
    const cached = JSON.parse(session.getItem(key) || "null");
    if (cached && Date.now() - cached.at < 600000) return cached.data;
  } catch {}
  try {
    const data = await gh(`/users/${encodeURIComponent(name)}`);
    session.setItem(key, JSON.stringify({ at: Date.now(), data }));
    return data;
  } catch (e) {
    if (e.status === 404) return null;
    return {};
  }
}

(async () => {
  if (!/^[A-Za-z0-9-]{1,39}$/.test(login)) {
    app.innerHTML = `<div class="notice box">${esc(t("userNotFound"))}<p><a class="btn" href="./">${esc(t("backToList"))}</a></p></div>`;
    return;
  }
  const isTheirs = x => x.owners.some(o => o.toLowerCase() === login.toLowerCase());
  let mods, huds, cfg;
  try {
    cfg = await config();
    mods = shownMods(await loadIndex()).filter(isTheirs);
    huds = (await loadHuds()).filter(isTheirs);
  } catch {
    app.innerHTML = `<div class="notice box error">${esc(t("loadError"))}</div>`;
    return;
  }
  mods.sort((a, b) => b.downloads - a.downloads || b.updated.localeCompare(a.updated));
  huds.sort((a, b) => b.downloads - a.downloads || b.updated.localeCompare(a.updated));
  const works = [...mods, ...huds];
  const gp = await profile(login);
  if (gp === null && !works.length) {
    app.innerHTML = `<div class="notice box">${esc(t("userNotFound"))}<p><a class="btn" href="./">${esc(t("backToList"))}</a></p></div>`;
    return;
  }
  const shown = gp?.login || works[0]?.owners.find(o => o.toLowerCase() === login.toLowerCase()) || login;
  document.title = `${shown} - Pojarush Mods`;
  const total = works.reduce((n, w) => n + w.downloads, 0);
  const mine = auth.user?.login?.toLowerCase() === login.toLowerCase();
  const since = gp?.created_at ? t("onGithubSince", { d: fmtMonth(gp.created_at) }) : "";
  app.innerHTML = `
    <section class="profile">
      <img class="avatar-l" src="${esc(avatarUrl(shown, 192))}" alt="">
      <div class="profile-text">
        <h1>${esc(gp?.name || shown)}</h1>
        ${gp?.name && gp.name !== shown ? `<p class="muted">@${esc(shown)}</p>` : ""}
        ${gp?.bio ? `<p class="summary">${esc(gp.bio)}</p>` : ""}
      </div>
      <div class="profile-actions">
        <a class="btn" href="https://github.com/${mine ? "settings/profile" : encodeURIComponent(shown)}" target="_blank" rel="noopener">${mine ? ICONS.edit : ICONS.external}${esc(t(mine ? "editOnGithub" : "viewOnGithub"))}</a>
        ${mine ? `<button type="button" class="btn" id="logout">${esc(t("logout"))}</button>` : ""}
      </div>
      <div class="mod-stats">
        <span class="stat">${ICONS.cube}${esc(works.length === 1 ? t("projectCount") : t("projectsCount", { n: fmtNumber(works.length) }))}</span>
        <span class="dotsep"></span>
        <span class="stat">${ICONS.download}${esc(t("downloads", { n: fmtNumber(total) }))}</span>
        ${since ? `<span class="dotsep"></span><span class="stat">${ICONS.clock}${esc(since)}</span>` : ""}
      </div>
    </section>
    ${huds.length ? `<h2 class="section-title">${esc(t("kind_huds"))}</h2><div class="results huds">${huds.map(h => hudCard(h, cfg.launchers)).join("")}</div>` : ""}
    ${mods.length ? `<h2 class="section-title">${esc(t("kind_mods"))}</h2><div class="results mods">${mods.map(modCard).join("")}</div>` : ""}
    ${works.length ? "" : `<div class="empty invite"><p>${esc(t("noProjects"))}</p>${mine ? `<div class="mod-actions"><a class="btn primary" href="upload-hud.html">${esc(t("uh_title"))}</a><a class="btn" href="upload.html">${esc(t("nav_upload"))}</a></div>` : ""}</div>`}`;
  app.querySelector("#logout")?.addEventListener("click", () => { auth.clear(); location.href = "./"; });
})();
