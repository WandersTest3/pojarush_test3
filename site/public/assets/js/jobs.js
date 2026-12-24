import { ICONS, auth, config, esc, gh, local, t } from "./core.js";

const KEY = "pm_jobs";
const GONE = "pm_gone";
const BOT = "github-actions[bot]";
const HOUR = 3600000;
const SLOW_BOT = 5 * 60000;
const SLOW_SITE = 4 * 60000;
export const STEPS = ["prepare", "send", "check", "live"];

const wakes = new Set();
document.addEventListener("visibilitychange", () => {
  if (!document.hidden) [...wakes].forEach(wake => wake());
});
function sleep(ms) {
  return new Promise(resolve => {
    const wake = () => { clearTimeout(timer); wakes.delete(wake); resolve(); };
    const timer = setTimeout(wake, ms);
    wakes.add(wake);
  });
}

function readList(key) {
  try {
    const list = JSON.parse(local.getItem(key) || "[]");
    return Array.isArray(list) ? list : [];
  } catch {
    return [];
  }
}
const jobs = () => readList(KEY).filter(j => Date.now() - j.at < 24 * HOUR);
function saveJob(job) {
  local.setItem(KEY, JSON.stringify([...jobs().filter(j => j.issue !== job.issue), job]));
}
function dropJob(job) {
  local.setItem(KEY, JSON.stringify(jobs().filter(j => j.issue !== job.issue)));
}

export function isGone(kind, id, updated) {
  return readList(GONE).some(g => g.kind === kind && g.id === id && Date.now() - g.at < HOUR && Date.parse(updated) < g.at);
}
function setGone(job, on) {
  const rest = readList(GONE).filter(g => Date.now() - g.at < HOUR && !(g.kind === job.kind && g.id === job.id));
  local.setItem(GONE, JSON.stringify(on ? [...rest, { kind: job.kind, id: job.id, at: job.at }] : rest));
}

function base64(buf) {
  const bytes = new Uint8Array(buf);
  let bin = "";
  for (let i = 0; i < bytes.length; i += 0x8000) bin += String.fromCharCode.apply(null, bytes.subarray(i, i + 0x8000));
  return btoa(bin);
}

function postBlob(repo, buf, onBytes) {
  return new Promise((resolve, reject) => {
    const xhr = new XMLHttpRequest();
    xhr.open("POST", `https://api.github.com/repos/${repo}/git/blobs`);
    xhr.setRequestHeader("Authorization", `Bearer ${auth.token}`);
    xhr.setRequestHeader("Accept", "application/vnd.github+json");
    xhr.timeout = 5 * 60000;
    xhr.upload.onprogress = e => e.lengthComputable && onBytes((e.loaded / e.total) * buf.byteLength);
    xhr.onload = () => {
      let data = null;
      try { data = JSON.parse(xhr.responseText); } catch {}
      if (xhr.status === 201 && data?.sha) return resolve(data.sha);
      if (xhr.status === 401) auth.clear();
      reject(Object.assign(new Error(data?.message || `GitHub ${xhr.status}`), { status: xhr.status }));
    };
    xhr.onerror = xhr.ontimeout = () => reject(new Error(t("st_offline")));
    xhr.send(JSON.stringify({ content: base64(buf), encoding: "base64" }));
  });
}

async function retry(run, times = 3) {
  for (let left = times - 1; ; left--) {
    try {
      return await run();
    } catch (e) {
      if (!left || (e.status >= 400 && e.status < 500 && e.status !== 409)) throw e;
      await sleep(2000);
    }
  }
}

async function uploadsRepo(cfg) {
  const repo = `${auth.user.login}/${cfg.uploadsRepo}`;
  try {
    const found = await gh(`/repos/${repo}`);
    if (found.private) throw new Error(t("st_private", { repo }));
    return found.full_name;
  } catch (e) {
    if (e.status !== 404) throw e;
  }
  const made = await gh("/user/repos", {
    method: "POST",
    body: { name: cfg.uploadsRepo, description: "Files sent to the Pojarush Mods site", auto_init: true, has_issues: false, has_wiki: false, has_projects: false }
  });
  await retry(() => gh(`/repos/${made.full_name}/git/ref/heads/${made.default_branch}`).catch(e => { throw Object.assign(e, { status: 409 }); }), 10);
  return made.full_name;
}

async function sendFiles(cfg, files, report) {
  report("prepare", 0);
  const repo = await uploadsRepo(cfg);
  const total = files.reduce((n, [, buf]) => n + buf.byteLength, 0) || 1;
  const sent = files.map(() => 0);
  const tree = [];
  report("send", 0);
  const queue = files.map((file, i) => [i, ...file]);
  const worker = async () => {
    for (let item; (item = queue.shift());) {
      const [i, path, buf] = item;
      const sha = await retry(() => postBlob(repo, buf, bytes => {
        sent[i] = bytes;
        report("send", sent.reduce((a, b) => a + b, 0) / total);
      }));
      tree.push({ path, mode: "100644", type: "blob", sha });
    }
  };
  await Promise.all([worker(), worker(), worker()]);
  const { sha: treeSha } = await gh(`/repos/${repo}/git/trees`, { method: "POST", body: { tree } });
  const { sha: commit } = await gh(`/repos/${repo}/git/commits`, { method: "POST", body: { message: "Sent from the Pojarush Mods site", tree: treeSha, parents: [] } });
  const ref = `heads/site-${Date.now()}`;
  await gh(`/repos/${repo}/git/refs`, { method: "POST", body: { ref: `refs/${ref}`, sha: commit } });
  return { repo, commit, ref };
}

export async function send({ verb, kind, root, id, name, page, meta, files = [] }, report) {
  const cfg = await config();
  const source = files.length ? await sendFiles(cfg, files, report) : null;
  if (!source) report("send", 0.5);
  const body = { v: 1, root, id, meta, ...(source ? { files: files.map(f => f[0]), repo: source.repo, commit: source.commit } : {}) };
  const json = JSON.stringify(body).replace(/`/g, "\\u0060");
  const issue = await retry(() => gh(`/repos/${cfg.repo}/issues`, {
    method: "POST",
    body: { title: `[site] ${verb} ${kind} ${id}`, body: `Sent from the Pojarush Mods site. The bot answers here and closes this issue.\n\n\`\`\`json\n${json}\n\`\`\`\n` }
  }), 2);
  const job = { issue: issue.number, verb, kind, id, name, page, at: Date.now(), step: "check", ...(source ? { repo: source.repo, ref: source.ref } : {}) };
  saveJob(job);
  if (verb === "delete") setGone(job, true);
  return job;
}

async function botAnswer(cfg, job) {
  const list = await gh(`/repos/${cfg.repo}/issues/${job.issue}/comments?per_page=30`);
  const said = list.find(c => c.user?.login === BOT)?.body;
  if (!said) return null;
  return said.startsWith("✅") ? { ok: true } : { ok: false, why: said.split("\n\n").slice(1).join("\n\n").trim() || said.replace(/^❌\s*/, "") };
}

async function isLive(job) {
  const r = await fetch(`state.json?t=${Date.now()}`, { cache: "no-store" });
  return r.ok && ((await r.json()).done || []).includes(job.issue);
}

function finish(job) {
  dropJob(job);
  if (job.ref) gh(`/repos/${job.repo}/git/refs/${job.ref}`, { method: "DELETE" }).catch(() => {});
}

export async function follow(job, report) {
  const cfg = await config();
  const started = Date.now();
  while (job.step === "check") {
    report("check");
    const answer = await botAnswer(cfg, job).catch(() => null);
    if (answer && !answer.ok) {
      finish(job);
      if (job.verb === "delete") setGone(job, false);
      return { state: "refused", why: answer.why };
    }
    if (answer) {
      job.step = "live";
      saveJob(job);
      break;
    }
    if (Date.now() - started > SLOW_BOT) return { state: "late", why: t("late_bot") };
    await sleep(3000);
  }
  const saved = Date.now();
  for (;;) {
    report("live");
    if (await isLive(job).catch(() => false)) {
      finish(job);
      return { state: "done" };
    }
    if (Date.now() - saved > SLOW_SITE) return { state: "late", why: t("late_live") };
    await sleep(3000);
  }
}

const openText = job => t(job.kind === "hud" ? "uh_openPage" : "up_openPage");
export const doneText = job => t(`ok_${job.verb}`, { name: job.name });

function announce(text) {
  const title = document.title;
  document.title = `✓ ${text}`;
  try { navigator.vibrate?.(120); } catch {}
  setTimeout(() => { document.title = title; }, 15000);
}

export function dock() {
  const shown = new Map();
  let box = null;
  const card = job => {
    if (!box) {
      box = document.createElement("section");
      box.className = "dock";
      box.setAttribute("aria-live", "polite");
      document.body.append(box);
    }
    const el = document.createElement("div");
    el.className = "dock-job";
    box.append(el);
    return el;
  };
  const watch = async job => {
    if (shown.has(job.issue)) return;
    const el = card(job);
    shown.set(job.issue, el);
    const paint = (state, text, action = "") => {
      el.dataset.state = state;
      el.innerHTML = `<span class="dock-mark" aria-hidden="true"></span><p><strong>${esc(state === "done" ? doneText(job) : t(`job_${job.verb}`, { name: job.name }))}</strong>${text ? `<small>${esc(text)}</small>` : ""}</p>${action}`;
      el.querySelector("[data-a=x]")?.addEventListener("click", () => { el.remove(); });
    };
    const close = `<button type="button" class="dock-x" data-a="x" aria-label="${esc(t("close"))}">${ICONS.close}</button>`;
    const result = await follow(job, step => { if (el.dataset.step !== step) { el.dataset.step = step; paint("now", t(`st_${step}`)); } });
    const open = job.verb !== "delete" && result.state === "done" ? `<a class="btn small" href="${esc(job.page)}">${esc(openText(job))}</a>` : "";
    paint(result.state, result.why || "", open + close);
    if (result.state === "done") announce(doneText(job));
  };
  jobs().forEach(watch);
}

export async function runJob(app, title, request, { again = "", openLabel = "" } = {}) {
  app.innerHTML = `<h1 class="page-title">${esc(title)}</h1>
    <div class="job" data-state="now">
      <div class="job-sky" aria-hidden="true"><i class="job-sun"></i><i class="job-land"></i></div>
      <ol class="steps">${STEPS.map(k => `<li data-step="${k}"><span class="dot"></span><span>${esc(t(`st_${k}`))}</span><b></b></li>`).join("")}</ol>
    </div>
    <div id="outcome" role="status"></div>`;
  window.scrollTo(0, 0);
  const box = app.querySelector(".job");
  const outcome = app.querySelector("#outcome");
  let at = "prepare";
  const mark = (step, part = 0) => {
    at = step;
    const n = STEPS.indexOf(step);
    box.style.setProperty("--rise", String((n + part) / STEPS.length));
    STEPS.forEach((k, i) => {
      const li = app.querySelector(`[data-step="${k}"]`);
      li.className = i < n ? "done" : i === n ? "now" : "";
      li.querySelector("b").textContent = i === n && k === "send" && part ? `${Math.min(99, Math.round(part * 100))}%` : "";
    });
  };
  const fail = why => {
    box.dataset.state = "fail";
    app.querySelector(`[data-step="${at}"]`).className = "fail";
    outcome.innerHTML = `<div class="notice box error"><p>${esc(why)}</p><div class="mod-actions">${again}</div></div>`;
    outcome.scrollIntoView({ block: "nearest" });
  };
  const guard = e => e.preventDefault();
  window.addEventListener("beforeunload", guard);
  let job;
  mark("prepare");
  try {
    job = await send(request, mark);
  } catch (e) {
    return fail(e.status === 401 ? t("st_session") : t("up_failed", { e: e instanceof TypeError ? t("st_offline") : e.message }));
  } finally {
    window.removeEventListener("beforeunload", guard);
  }
  outcome.innerHTML = `<p class="muted">${esc(t("st_leave"))}</p>`;
  const result = await follow(job, step => mark(step, 0.4));
  if (result.state === "refused") return fail(t("up_refused", { e: result.why }));
  if (result.state === "late") {
    box.dataset.state = "late";
    outcome.innerHTML = `<div class="notice box"><p>${esc(result.why)}</p></div>`;
    return;
  }
  box.dataset.state = "done";
  box.style.setProperty("--rise", "1");
  STEPS.forEach(k => { app.querySelector(`[data-step="${k}"]`).className = "done"; });
  const secs = Math.round((Date.now() - job.at) / 1000);
  outcome.innerHTML = `<div class="job-done"><h2>${esc(doneText(job))}</h2><p class="muted">${esc(t("ok_time", { s: secs }))}</p>
    <div class="mod-actions"><a class="btn primary" href="${esc(job.page || "./")}">${esc(openLabel || (job.verb === "delete" ? t("backToList") : openText(job)))}</a></div></div>`;
  outcome.scrollIntoView({ block: "nearest" });
  announce(doneText(job));
}
