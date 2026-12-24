import { ICONS, auth, chrome, config, esc, fmtSize, iconUrl, kindSwitch, loadIndex, safeUrl, sheet, sideTag, t, typeTag } from "./core.js";
import { MIB, bindFields, setLicense, fieldsHtml, newState, paintCats, paintDesc, paintGallery, payload, setIcon, showError, validateFields } from "./form.js";
import { readHmod } from "./hmod.js";
import { runJob } from "./jobs.js";

chrome("upload");
const app = document.getElementById("app");
let cfg, index;
const s = { ...newState(), file: null, mod: null, existing: null };

function notice(html, error = false) {
  app.innerHTML = `<div class="notice box${error ? " error" : ""}">${html}</div>`;
}

function form() {
  app.innerHTML = `
    ${kindSwitch("mod")}
    <h1 class="page-title">${esc(t("up_title"))}</h1>
    <form class="form" id="form" novalidate>
      <div>
        <span class="label">${esc(t("up_file"))}</span>
        <label class="drop" id="drop">${ICONS.upload}<span id="dropText">${esc(t("up_pick"))}</span>
          <span class="hint">${esc(t("up_limit", { n: cfg.maxModMiB }))}</span>
          <input type="file" id="hmod" accept=".hmod"></label>
      </div>
      <div id="modPreview" hidden></div>
      <div class="notice box error" id="formError" role="alert" hidden></div>
      <div id="fields" hidden>${fieldsHtml(cfg, "new")}</div>
    </form>`;
  const drop = app.querySelector("#drop");
  const input = app.querySelector("#hmod");
  input.onchange = () => input.files[0] && pickHmod(input.files[0]);
  drop.addEventListener("dragover", e => { e.preventDefault(); drop.classList.add("over"); });
  drop.addEventListener("dragleave", () => drop.classList.remove("over"));
  drop.addEventListener("drop", e => {
    e.preventDefault();
    drop.classList.remove("over");
    if (e.dataTransfer.files[0]) pickHmod(e.dataTransfer.files[0]);
  });
  bindFields(app, cfg, s, "new");
  app.querySelector("#form").addEventListener("submit", e => { e.preventDefault(); publish(); });
}

async function pickHmod(file) {
  showError(app, "");
  app.querySelector("#fields").hidden = true;
  app.querySelector("#modPreview").hidden = true;
  s.file = s.mod = s.existing = null;
  if (!file.name.toLowerCase().endsWith(".hmod")) return showError(app, t("up_notHmod"));
  if (file.size > cfg.maxModMiB * MIB) return showError(app, t("up_tooBig", { file: file.name, n: cfg.maxModMiB }));
  let mod;
  try {
    mod = await readHmod(file);
  } catch (e) {
    return showError(app, t("up_badHmod", { e: e.message }));
  }
  const m = mod.manifest;
  if (!/^[a-z0-9_]{1,64}$/.test(m.id)) return showError(app, t("up_badHmod", { e: `id "${m.id}"` }));
  if (!/^[A-Za-z0-9._+-]{1,64}$/.test(m.version)) return showError(app, t("up_badHmod", { e: `version "${m.version}"` }));
  const existing = (index.projects || []).find(p => p.id === m.id) || null;
  const me = auth.user.login.toLowerCase();
  if (existing && !existing.owners.some(o => o.toLowerCase() === me)) {
    return showError(app, t("up_notOwner", { id: m.id, owners: existing.owners.join(", ") }));
  }
  if (existing?.versions.some(v => v.version === m.version)) return showError(app, t("up_sameVersion", { v: m.version }));
  s.file = file;
  s.mod = mod;
  s.existing = existing;
  app.querySelector("#dropText").textContent = `${file.name} · ${fmtSize(file.size)}`;

  const iconSrc = mod.icon ? URL.createObjectURL(mod.icon) : existing ? iconUrl(existing) : "assets/img/icon-default.svg";
  const caps = Array.isArray(m.capabilities) ? m.capabilities : [];
  const pv = app.querySelector("#modPreview");
  pv.innerHTML = `<div class="preview">
    <img class="mod-icon" src="${esc(iconSrc)}" alt="">
    <h2 class="card-title">${esc(m.name)} <span class="by">${esc(m.version)}</span></h2>
    <p class="card-summary">${esc(existing ? t("up_update", { name: existing.name }) : t("up_newMod"))} · <code>${esc(m.id)}</code></p>
    <div class="facts">${sideTag(m.side)} ${typeTag(mod.code)} ${caps.map(c => `<span class="tag">${esc(c)}</span>`).join(" ")}</div>
  </div>`;
  pv.hidden = false;

  const desc = typeof m.description === "string" ? m.description : "";
  app.querySelector("#summary").value = (existing?.summary || desc.replace(/\s+/g, " ").trim()).slice(0, 160);
  app.querySelector("#summary").dispatchEvent(new Event("input"));
  app.querySelector("#description").value = existing ? existing.description || "" : desc;
  s.cats = new Set(existing?.site?.categories || []);
  paintCats(app, s);

  const site = existing?.site || {};
  s.gallery = (site.gallery || []).map(p => ({ kind: "keep", name: p.split("/").pop(), url: p }));
  s.featured = site.featured ? s.gallery.findIndex(g => site.featured.endsWith(g.name)) : -1;
  s.descImage = site.description_image ? { kind: "keep", url: site.description_image } : null;
  s.hadDescImage = Boolean(s.descImage);
  s.icon = null;
  s.detectedIcon = mod.icon ? URL.createObjectURL(mod.icon) : null;
  setIcon(app, s.detectedIcon);
  paintGallery(app, cfg, s);
  paintDesc(app, s);

  const pojarush = site.min_pojarush?.[existing?.versions?.[0]?.version];
  if (pojarush && cfg.pojarushVersions.includes(pojarush)) app.querySelector("#pojarush").value = pojarush;

  setLicense(app, (typeof m.license === "string" && m.license.trim()) || existing?.license || "");
  const src = m.contact?.sources || m.contact?.homepage || "";
  const kept = existing && !existing.source.startsWith(cfg.siteUrl) ? existing.source : "";
  app.querySelector("#source").value = safeUrl(src) || kept;
  app.querySelector("#fields").hidden = false;
}

function confirmRights() {
  return new Promise(resolve => {
    const ask = sheet(`<h2>${esc(t("pc_title"))}</h2>
      <p>${esc(t("pc_question"))}</p>
      <button class="btn primary" data-a="yes">${esc(t("pc_yes"))}</button>
      <button class="btn" data-a="no">${esc(t("pc_no"))}</button>`);
    let done = false;
    const finish = v => { if (done) return; done = true; watch.disconnect(); resolve(v); };
    const watch = new MutationObserver(() => { if (!ask.el.isConnected) finish(false); });
    watch.observe(document.body, { childList: true });
    ask.el.querySelector('[data-a="yes"]').onclick = () => { finish(true); ask.close(); };
    ask.el.querySelector('[data-a="no"]').onclick = () => {
      finish(false);
      ask.close();
      const why = sheet(`<h2>${esc(t("pc_noTitle"))}</h2>
        <p>${esc(t("pc_no1"))}</p>
        <p>${esc(t("pc_no2"))}</p>
        <p>${esc(t("pc_no3"))}</p>
        <button class="btn" data-a="close">${esc(t("close"))}</button>`);
      why.el.querySelector('[data-a="close"]').onclick = why.close;
    };
  });
}

async function publish() {
  if (s.busy || !s.mod) return;
  const problem = validateFields(app, "new");
  if (problem) return showError(app, problem);
  s.busy = true;
  const agreed = await confirmRights();
  s.busy = false;
  if (!agreed) return;
  s.busy = true;
  const m = s.mod.manifest;
  const { meta, files } = await payload(app, s, "new");
  await runJob(app, t("up_title"), {
    verb: s.existing ? "edit" : "publish",
    kind: "mod",
    root: "submissions",
    id: m.id,
    name: `${m.name} ${m.version}`,
    page: `mod.html?id=${encodeURIComponent(m.id)}`,
    meta,
    files: [["mod.hmod", await s.file.arrayBuffer()], ...files]
  }, { again: `<a class="btn primary" href="upload.html">${esc(t("up_title"))}</a>` });
  s.busy = false;
}

(async () => {
  cfg = await config();
  const tutorial = `<h2>${esc(t("tut_title"))}</h2>
    <ol class="tutorial">${[1, 2, 3, 4, 5].map(n => `<li>${esc(t(`tut_${n}`))}</li>`).join("")}</ol>`;
  if (!(await auth.enabled())) return notice(`<p>${esc(t("loginOff"))}</p>${tutorial}`);
  if (!auth.user || !auth.token) {
    notice(`<h1 class="page-title">${esc(t("up_title"))}</h1><p>${esc(t("loginWhy"))}</p>
      <p><button class="btn primary" id="login">${esc(t("login"))}</button></p>${tutorial}`);
    app.querySelector("#login").onclick = () => auth.login();
    return;
  }
  try {
    index = await loadIndex();
  } catch {
    return notice(esc(t("loadError")), true);
  }
  form();
})();
