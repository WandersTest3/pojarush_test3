import { ICONS, auth, chrome, config, esc, fmtSize, kindSwitch, loadHuds, t } from "./core.js";
import { MIB, checkImage, lighter, showError } from "./form.js";
import { runJob } from "./jobs.js";

chrome("upload");
const app = document.getElementById("app");
const editId = new URLSearchParams(location.search).get("id") || "";
let cfg, huds, existing;
const s = { controls: null, icons: null, images: [], launchers: new Set(), busy: false };

function notice(html, error = false) {
  app.innerHTML = `<div class="notice box${error ? " error" : ""}">${html}</div>`;
}

function slug(name) {
  return name.toLowerCase().normalize("NFD").replace(/[̀-ͯ]/g, "").replace(/[^a-z0-9]+/g, "_").replace(/^_+|_+$/g, "").slice(0, 64);
}

function currentId() {
  return existing ? existing.id : slug(app.querySelector("#name").value);
}

function form() {
  app.innerHTML = `
    ${kindSwitch("hud")}
    <h1 class="page-title">${esc(t("uh_title"))}</h1>
    ${existing ? `<div class="notice box">${esc(t("uh_updating"))}</div>` : ""}
    <form class="form" id="form" novalidate>
      <div>
        <label for="name">${esc(t("uh_name"))}</label>
        <input class="input" id="name" maxlength="60" autocomplete="off" value="${esc(existing?.name || "")}"${existing ? " readonly" : ""}>
        <span class="hint" id="idHint"></span>
      </div>
      <div>
        <label for="summary">${esc(t("uh_summary"))}</label>
        <input class="input" id="summary" maxlength="160" autocomplete="off" value="${esc(existing?.summary || "")}">
      </div>
      <div>
        <label for="description">${esc(t("uh_description"))}</label>
        <textarea id="description" maxlength="20000">${esc(existing?.description || "")}</textarea>
      </div>
      <fieldset class="launcher-pick">
        <legend class="label">${esc(t("uh_launchers"))}</legend>
        ${(cfg.launchers || []).map(l => `<label class="l-opt"><input type="checkbox" value="${esc(l.id)}"${s.launchers.has(l.id) ? " checked" : ""}>
          <img class="l-icon" src="${esc(l.icon)}" alt=""><span>${esc(l.name)}</span></label>`).join("")}
      </fieldset>
      <div>
        <span class="label">${esc(t("uh_controls"))}</span>
        <label class="drop">${ICONS.upload}<span id="controlsText">${esc(t("uh_controlsPick"))}</span>
          <span class="hint">${esc(t("uh_jsonLimit", { n: cfg.maxHudJsonMiB }))}</span>
          <input type="file" id="controls" accept=".json,application/json"></label>
      </div>
      <div>
        <span class="label">${esc(t("uh_icons"))}</span>
        <label class="drop">${ICONS.upload}<span id="iconsText">${esc(t("uh_iconsPick"))}</span>
          <span class="hint">${esc(t("uh_zipLimit", { n: cfg.maxHudZipMiB }))}</span>
          <input type="file" id="icons" accept=".zip,application/zip"></label>
      </div>
      <div>
        <span class="label">${esc(t("uh_images"))}</span>
        <span class="hint">${esc(t("uh_imagesHint", { n: cfg.maxHudImages }))}</span>
        <div class="g-grid" id="images" style="margin-top:8px"></div>
        <input type="file" id="imageInput" accept="image/png,image/jpeg,image/webp" multiple hidden>
      </div>
      <div class="notice box error" id="formError" role="alert" hidden></div>
      <button class="btn primary" type="submit" id="submitBtn">${esc(t("uh_submit"))}</button>
    </form>`;
  const name = app.querySelector("#name");
  const hint = () => {
    const id = currentId();
    app.querySelector("#idHint").textContent = id ? t("uh_idLabel", { id }) : "";
  };
  name.addEventListener("input", hint);
  hint();
  app.querySelector(".launcher-pick").addEventListener("change", e => {
    if (e.target.checked) s.launchers.add(e.target.value);
    else s.launchers.delete(e.target.value);
  });
  app.querySelector("#controls").onchange = e => pickControls(e.target.files[0]);
  app.querySelector("#icons").onchange = e => pickIcons(e.target.files[0]);
  app.querySelector("#imageInput").onchange = e => addImages([...e.target.files]);
  app.querySelector("#images").addEventListener("click", e => {
    const b = e.target.closest("[data-a]");
    if (!b) return;
    if (b.dataset.a === "add") app.querySelector("#imageInput").click();
    else {
      const [gone] = s.images.splice(Number(b.closest("[data-i]").dataset.i), 1);
      URL.revokeObjectURL(gone.url);
      paintImages();
    }
  });
  app.querySelector("#form").addEventListener("submit", e => { e.preventDefault(); post(); });
  paintImages();
}

function paintImages() {
  app.querySelector("#images").innerHTML = s.images.map((im, i) => `
    <div class="g-item" data-i="${i}"><img src="${esc(im.url)}" alt="">
      <button type="button" class="g-btn g-del" data-a="del" aria-label="${esc(t("up_removeImage"))}">${ICONS.close}</button></div>`).join("")
    + (s.images.length < cfg.maxHudImages ? `<button type="button" class="g-add" data-a="add">${ICONS.image}<span>${esc(t("uh_addImage"))}</span></button>` : "");
}

async function addImages(files) {
  showError(app, "");
  for (const file of files) {
    if (s.images.length >= cfg.maxHudImages) break;
    const bad = await checkImage(cfg, file, 200);
    if (bad) { showError(app, bad); continue; }
    s.images.push({ file, url: URL.createObjectURL(file) });
  }
  app.querySelector("#imageInput").value = "";
  paintImages();
}

async function pickControls(file) {
  showError(app, "");
  s.controls = null;
  app.querySelector("#controlsText").textContent = t("uh_controlsPick");
  if (!file) return;
  if (!file.name.toLowerCase().endsWith(".json")) return showError(app, t("uh_notJson"));
  if (file.size > cfg.maxHudJsonMiB * MIB) return showError(app, t("uh_tooBigFile", { file: file.name, n: cfg.maxHudJsonMiB }));
  try {
    const data = JSON.parse(await file.text());
    if (!data || typeof data !== "object" || !Object.keys(data).length) throw new Error("empty");
  } catch {
    return showError(app, t("uh_badJson", { file: file.name }));
  }
  s.controls = file;
  app.querySelector("#controlsText").textContent = `${file.name} · ${fmtSize(file.size)}`;
}

function pickIcons(file) {
  showError(app, "");
  s.icons = null;
  app.querySelector("#iconsText").textContent = t("uh_iconsPick");
  if (!file) return;
  if (!file.name.toLowerCase().endsWith(".zip")) return showError(app, t("uh_notZip"));
  if (file.size > cfg.maxHudZipMiB * MIB) return showError(app, t("uh_tooBigFile", { file: file.name, n: cfg.maxHudZipMiB }));
  s.icons = file;
  app.querySelector("#iconsText").textContent = `${file.name} · ${fmtSize(file.size)}`;
}

async function post() {
  if (s.busy) return;
  const name = app.querySelector("#name").value.trim();
  const summary = app.querySelector("#summary").value.trim();
  const id = currentId();
  const me = auth.user.login.toLowerCase();
  const taken = huds.find(h => h.id === id);
  if (!id || !name) return showError(app, t("uh_needName"));
  if (taken && !taken.owners.some(o => o.toLowerCase() === me)) return showError(app, t("uh_notOwner", { id, owners: taken.owners.join(", ") }));
  if (!summary) return showError(app, t("uh_needSummary"));
  if (!s.launchers.size) return showError(app, t("uh_needLauncher"));
  if (!s.controls) return showError(app, t("uh_needControls"));
  if (!s.images.length) return showError(app, t("uh_needImage"));
  s.busy = true;
  const meta = { name, summary, description: app.querySelector("#description").value.trim(), launchers: [...s.launchers] };
  const files = [["controls.json", await s.controls.arrayBuffer()]];
  if (s.icons) files.push(["icons.zip", await s.icons.arrayBuffer()]);
  files.push(...await Promise.all(s.images.map((im, i) => lighter(im.file, `preview-${i + 1}`, 1600))));
  await runJob(app, t("uh_title"), {
    verb: taken ? "edit" : "publish", kind: "hud", root: "huds", id, name, page: `hud.html?id=${encodeURIComponent(id)}`, meta, files
  }, { again: `<a class="btn primary" href="upload-hud.html${taken ? `?id=${encodeURIComponent(id)}` : ""}">${esc(t("uh_title"))}</a>` });
  s.busy = false;
}

(async () => {
  cfg = await config();
  if (!(await auth.enabled())) return notice(`<p>${esc(t("loginOff"))}</p>`);
  if (!auth.user || !auth.token) {
    notice(`<h1 class="page-title">${esc(t("uh_title"))}</h1><p>${esc(t("loginWhy"))}</p>
      <p><button class="btn primary" id="login">${esc(t("login"))}</button></p>`);
    app.querySelector("#login").onclick = () => auth.login();
    return;
  }
  try {
    huds = await loadHuds();
  } catch {
    return notice(esc(t("loadError")), true);
  }
  if (editId) {
    const h = huds.find(x => x.id === editId);
    if (h?.owners.some(o => o.toLowerCase() === auth.user.login.toLowerCase())) { existing = h; s.launchers = new Set(h.launchers || []); }
  }
  form();
})();
