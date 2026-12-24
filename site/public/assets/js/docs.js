import { ICONS, chrome, config, esc, markdown, t } from "./core.js";

chrome("docs");
const app = document.getElementById("app");
const raw = new URLSearchParams(location.search).get("p") || "";
const page = /^[a-z0-9-]{1,64}$/.test(raw) ? raw : "";
const START = "01-start-here";

const LOCAL = "https://docs.invalid/";

function docsHref(name) {
  return name ? `docs.html?p=${name}` : "docs.html";
}

function localTag(name) {
  return `${LOCAL}${name}`;
}

function rewrite(text, base) {
  let fence = false;
  return text.split("\n").map(line => {
    if (/^```/.test(line)) { fence = !fence; return line; }
    if (fence) return line;
    return line
      .replace(/\[([^\]]+)\]\(#[^)\s]*\)/g, "$1")
      .replace(/\]\(([^)\s]+)\)/g, (m, href) => {
        if (/^https:\/\//.test(href)) return m;
        const doc = /^(README|\d\d-[a-z0-9-]+)\.md(?:#.*)?$/.exec(href);
        if (doc) return `](${localTag(doc[1] === "README" ? "" : doc[1])})`;
        try { return `](${new URL(href, base).href})`; } catch { return m; }
      });
  }).join("\n");
}

async function main() {
  const cfg = await config();
  const blob = `https://github.com/${cfg.repo}/blob/main/`;
  const file = page || "README";
  const [index, res] = await Promise.all([
    fetch("docs/index.json", { cache: "no-cache" }).then(r => r.json()),
    fetch(`docs/${file}.md`, { cache: "no-cache" })
  ]);
  if (!res.ok) throw new Error(String(res.status));
  const text = await res.text();
  const pages = index.pages || [];
  const at = pages.findIndex(p => p.page === page);
  const title = (/^#\s+(.+)$/m.exec(text) || [])[1] || t("docs_title");
  document.title = `${title} - Pojarush Mods`;

  const lead = page ? "" : `<a class="btn primary" href="${esc(docsHref(START))}">${ICONS.book}<span>${esc(t("docs_start"))}</span></a>`;
  const note = document.documentElement.lang.startsWith("en") ? "" : `<p class="muted">${esc(t("docs_note"))}</p>`;
  const prev = at > 0 ? `<a class="btn" href="${esc(docsHref(pages[at - 1].page))}">${ICONS.left}<span>${esc(t("docs_prev"))}: ${esc(pages[at - 1].title)}</span></a>` : "";
  const next = at >= 0 && at < pages.length - 1 ? `<a class="btn" href="${esc(docsHref(pages[at + 1].page))}">${esc(t("docs_next"))}: ${esc(pages[at + 1].title)}${ICONS.right}</a>` : "";
  const all = page ? `<a class="btn" href="docs.html">${esc(t("docs_all"))}</a>` : "";

  app.innerHTML = `<article class="docs">
    ${note}${lead}
    <div class="panel md">${markdown(rewrite(text, `${blob}docs/mods/`), { wrap: true })}</div>
    <div class="docs-nav">${prev}${next}${all}<a class="btn" href="${esc(`${blob}docs/mods/${file}.md`)}" target="_blank" rel="noopener">${ICONS.external}<span>${esc(t("editOnGithub"))}</span></a></div>
  </article>`;
  app.querySelectorAll(".md a[href]").forEach(a => {
    const href = a.getAttribute("href");
    if (!href.startsWith(LOCAL)) return;
    a.setAttribute("href", docsHref(href.slice(LOCAL.length)));
    a.removeAttribute("target");
    a.removeAttribute("rel");
  });
  window.scrollTo(0, 0);
}

main().catch(() => {
  app.innerHTML = `<div class="notice box"><p>${esc(t("docs_loadError"))}</p></div>`;
});
