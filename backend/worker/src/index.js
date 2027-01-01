const GITHUB = "https://api.github.com";
const MB = 1024 * 1024;
const TYPES = {
  zip: "application/zip",
  txt: "text/plain",
  log: "text/plain",
  jpg: "image/jpeg",
  jpeg: "image/jpeg",
  png: "image/png",
  webp: "image/webp",
  mp4: "video/mp4",
  webm: "video/webm",
  mov: "video/quicktime",
  "3gp": "video/3gpp",
  mkv: "video/x-matroska",
};
const BRASILIA = -3 * 3600 * 1000;
const hits = new Map();
/** How many a launcher sends in 24 hours of each: the reports of one area, the general ones, and the
 * suggestions. Launchers before 3.0.5 don't say which. */
const PER_DAY = { "": 3, rust: 3, java: 3, general: 3, suggestion: 5 };
const DAY = 24 * 3600 * 1000;
/** The SHA-256 of the owner's launcher ID: it reports without limits and may open the developer window. */
const OWNER = "e14b45b2df862e5eb4578cbed5d083ff9cb8fe3f65b4d486c923073729cc7aa4";
const CODE_LIFE = 10 * 60 * 1000;
const CODES_PER_HOUR = 6;

/** The times of one launcher's reports in the last 24 hours. One object for each launcher ID and
 * each connection, both kept only as a hash; it forgets everything a day after the last report. */
export class ReportLimit {
  constructor(state) {
    this.storage = state.storage;
  }

  async fetch(request) {
    const { undo, max } = await request.json();
    const now = Date.now();
    const sent = ((await this.storage.get("sent")) || []).filter((t) => now - t < DAY);
    if (undo) {
      await this.storage.put("sent", sent.filter((t) => t !== undo));
      return Response.json({ ok: true });
    }
    if (sent.length >= max) return Response.json({ ok: false, next: sent[0] + DAY });
    sent.push(now);
    await this.storage.put("sent", sent);
    await this.storage.setAlarm(now + DAY);
    return Response.json({ ok: true, at: now });
  }

  async alarm() {
    await this.storage.deleteAll();
  }
}

const DISCORD = "https://discord.com/api/v10";
const ID = /PJ-[0-9A-Z]{4}-[0-9A-Z]{4}-[0-9A-Z]{4}-[0-9A-Z]{4}/i;
const SYNC_EVERY = 5 * 60 * 1000;
const REPLIES_PER_DAY = 20;
const SAID_KEPT = 30 * 24 * 3600 * 1000;

async function idHash(id) {
  return sha256hex("id:" + id);
}

async function discordGet(env, path) {
  const res = await fetch((env.DISCORD_API || DISCORD) + path, {
    headers: { authorization: "Bot " + env.DISCORD_BOT_TOKEN, "user-agent": "DiscordBot (https://github.com/WandersTest3/Pojarush_Test3, 1.0)" },
  });
  if (res.status === 404) return null;
  if (!res.ok) throw new Error("discord " + res.status);
  return res.json();
}

/** Which posts of the report forum are about which launcher, by the hash of the launcher's ID: the
 * reports it sent, and the posts whose title names it. One object for the whole forum, and another
 * ("owner") for the developer window: the code sent to the forum and the token it was traded for. */
export class Inbox {
  constructor(state, env) {
    this.state = state;
    this.storage = state.storage;
    this.env = env;
  }

  async fetch(request) {
    const { op, hash, thread, code, text } = await request.json();
    if (op === "newCode") {
      const asked = ((await this.storage.get("codesAsked")) || []).filter((t) => Date.now() - t < 3600 * 1000);
      if (asked.length >= CODES_PER_HOUR) return Response.json({});
      await this.storage.put("codesAsked", [...asked, Date.now()]);
      const fresh = String(100000000 + (crypto.getRandomValues(new Uint32Array(1))[0] % 900000000));
      await this.storage.put("code", { hash: await sha256hex("code:" + fresh), until: Date.now() + CODE_LIFE, tries: 0 });
      return Response.json({ code: fresh, thread: (await this.storage.get("codeThread")) || "" });
    }
    if (op === "codeThread") {
      await this.storage.put("codeThread", thread);
      return Response.json({ ok: true });
    }
    if (op === "login") {
      const kept = await this.storage.get("code");
      if (!kept || Date.now() > kept.until || kept.tries >= 5) return Response.json({ ok: false });
      if (kept.hash !== (await sha256hex("code:" + code))) {
        await this.storage.put("code", { ...kept, tries: kept.tries + 1 });
        return Response.json({ ok: false });
      }
      await this.storage.delete("code");
      const token = [...crypto.getRandomValues(new Uint8Array(32))].map((b) => b.toString(16).padStart(2, "0")).join("");
      await this.storage.put("token", await sha256hex("token:" + token));
      return Response.json({ ok: true, token });
    }
    if (op === "isOwner") {
      const kept = await this.storage.get("token");
      return Response.json({ ok: Boolean(kept) && kept === (await sha256hex("token:" + code)) });
    }
    if (op === "say") {
      const key = "d:" + (hash || "*");
      const random = crypto.getRandomValues(new Uint32Array(1))[0] % 4194304;
      const now = Date.now();
      const id = String(((BigInt(now) - 1420070400000n) << 22n) + BigInt(random));
      const kept = ((await this.storage.get(key)) || []).filter((m) => now - m.time < SAID_KEPT);
      await this.storage.put(key, [...kept, { id, thread, text, time: now }].slice(-20));
      return Response.json({ ok: true });
    }
    if (op === "add") {
      await this.link(thread, hash);
      return Response.json({ ok: true });
    }
    if (op === "drop") {
      await this.drop(thread);
      return Response.json({ ok: true });
    }
    try {
      await this.state.blockConcurrencyWhile(() => this.sync());
    } catch (e) {
      console.error("inbox: " + e);
    }
    const forum = (await this.storage.get("forum")) || {};
    const said = [...((await this.storage.get("d:*")) || []), ...((await this.storage.get("d:" + hash)) || [])].filter((m) => Date.now() - m.time < SAID_KEPT);
    return Response.json({ threads: (await this.storage.get("h:" + hash)) || [], owner: forum.owner || "", bot: forum.bot || "", said });
  }

  async link(thread, hash) {
    if ((await this.storage.get("t:" + thread)) !== undefined) return;
    await this.storage.put("t:" + thread, hash);
    if (!hash) return;
    const threads = (await this.storage.get("h:" + hash)) || [];
    await this.storage.put("h:" + hash, [...threads, thread].slice(-10));
  }

  async drop(thread) {
    const hash = await this.storage.get("t:" + thread);
    await this.storage.delete("t:" + thread);
    if (!hash) return;
    const threads = ((await this.storage.get("h:" + hash)) || []).filter((t) => t !== thread);
    if (threads.length) await this.storage.put("h:" + hash, threads);
    else await this.storage.delete("h:" + hash);
  }

  async sync() {
    const now = Date.now();
    if (now - ((await this.storage.get("synced")) || 0) < SYNC_EVERY) return;
    await this.storage.put("synced", now);
    let forum = await this.storage.get("forum");
    if (!forum || !forum.owner) {
      const hook = await (await fetch(this.env.DISCORD_REPORTS_WEBHOOK)).json();
      const guild = await discordGet(this.env, "/guilds/" + hook.guild_id);
      forum = { guild: String(hook.guild_id), channel: String(hook.channel_id), owner: String((guild && guild.owner_id) || "") };
      await this.storage.put("forum", forum);
    }
    if (!forum.bot) {
      const me = await discordGet(this.env, "/users/@me");
      forum = { ...forum, bot: String((me && me.id) || "") };
      await this.storage.put("forum", forum);
    }
    const active = await discordGet(this.env, `/guilds/${forum.guild}/threads/active`);
    const archived = await discordGet(this.env, `/channels/${forum.channel}/threads/archived/public?limit=100`);
    const posts = [...((active && active.threads) || []).filter((t) => t.parent_id === forum.channel), ...((archived && archived.threads) || [])];
    let read = 0;
    for (const post of posts) {
      const id = String(post.id);
      if ((await this.storage.get("t:" + id)) !== undefined) continue;
      let found = ID.exec(post.name || "");
      if (!found) {
        // A free worker makes 50 requests at a time: the rest waits for the next look.
        if (++read > 30) break;
        found = ID.exec(JSON.stringify((await discordGet(this.env, `/channels/${id}/messages/${id}`)) || {}));
      }
      await this.link(id, found ? await idHash(normalizeId(found[0])) : "");
    }
  }
}

const NAME_KEPT = 30 * DAY;
const PLAYING = 12 * 60 * 1000;
const NAMES_EACH = 6;
const CHANGES_PER_DAY = 60;
/** Whose word counts more about a name: the launcher's own author's, a Microsoft account's, an Ely.by account's, then who came first. */
const RANK = { owner: 3, ms: 2, ely: 1, offline: 0 };
const PLAYER_NAME = /^[A-Za-z0-9_]{2,16}$/;

/** Who plays with Pojarush, by the player's name: the skin and the cape the others see, and when they last played.
 * One object for everybody. A name is its launcher's while it is used, by the hash of the launcher's ID. */
export class Players {
  constructor(state) {
    this.storage = state.storage;
  }

  async fetch(request) {
    const url = new URL(request.url);
    if (request.method === "GET") {
      const kept = await this.storage.get("x:" + url.pathname.slice(1));
      return kept ? new Response(kept.png) : new Response(null, { status: 404 });
    }
    const body = await request.json();
    if (body.op === "find") return Response.json(await this.find(body));
    if (body.op === "leave") return Response.json(await this.leave(body.owner));
    return Response.json(await this.enter(body));
  }

  async find({ names, me, owner, playing }) {
    const now = Date.now();
    if (me) {
      const mine = await this.storage.get("n:" + me.toLowerCase());
      if (mine && mine.owner === owner) await this.storage.put("n:" + me.toLowerCase(), { ...mine, seen: playing ? now : 0, used: now });
    }
    const players = {};
    const kept = await this.storage.get(names.map(([name]) => "n:" + name.toLowerCase()));
    for (const [name, uuid] of names) {
      const one = kept.get("n:" + name.toLowerCase());
      if (!one || one.name !== name || now - one.used > NAME_KEPT) continue;
      // On a server that asks Mojang who the players are, only the account itself is that player.
      const known = uuid.length === 32 && uuid[12] === "4";
      if (known && one.uuid !== uuid) continue;
      players[name] = { playing: now - one.seen < PLAYING, skin: one.skin, cape: one.cape, slim: one.slim };
    }
    return { players };
  }

  async enter({ owner, name, uuid, rank, skin, cape, slim }) {
    const now = Date.now();
    const key = "n:" + name.toLowerCase();
    const before = await this.storage.get(key);
    const theirs = before && before.owner !== owner && now - before.used < NAME_KEPT;
    if (theirs && before.rank >= rank && !(rank > 0 && uuid && before.uuid === uuid)) return { taken: true };
    const names = ((await this.storage.get("o:" + owner)) || []).filter((n) => n !== key);
    while (names.length >= NAMES_EACH) await this.forget(names.shift());
    if (theirs) await this.disown(before.owner, key);
    const next = { name, owner, uuid, rank, slim, skin: "", cape: "", seen: 0, used: now };
    for (const [what, png] of [["skin", skin], ["cape", cape]]) if (png) next[what] = await this.keep(png);
    await this.storage.put({ [key]: next, ["o:" + owner]: [...names, key] });
    if (before) for (const hash of [before.skin, before.cape]) await this.release(hash);
    return { skin: next.skin, cape: next.cape };
  }

  async keep(base64) {
    const png = base64ToBytes(base64);
    const digest = await crypto.subtle.digest("SHA-256", png);
    const hash = [...new Uint8Array(digest)].slice(0, 20).map((b) => b.toString(16).padStart(2, "0")).join("");
    const kept = await this.storage.get("x:" + hash);
    await this.storage.put("x:" + hash, { png: kept ? kept.png : png, uses: (kept ? kept.uses : 0) + 1 });
    return hash;
  }

  async release(hash) {
    const kept = hash && (await this.storage.get("x:" + hash));
    if (!kept) return;
    if (kept.uses > 1) await this.storage.put("x:" + hash, { ...kept, uses: kept.uses - 1 });
    else await this.storage.delete("x:" + hash);
  }

  async disown(owner, key) {
    const names = ((await this.storage.get("o:" + owner)) || []).filter((n) => n !== key);
    if (names.length) await this.storage.put("o:" + owner, names);
    else await this.storage.delete("o:" + owner);
  }

  async forget(key) {
    const one = await this.storage.get(key);
    if (!one) return;
    await this.storage.delete(key);
    for (const hash of [one.skin, one.cape]) await this.release(hash);
  }

  async leave(owner) {
    for (const key of (await this.storage.get("o:" + owner)) || []) await this.forget(key);
    await this.storage.delete("o:" + owner);
    return { ok: true };
  }
}

const SIGN_IN_LIFE = 15 * 60 * 1000;
const ID_LETTERS = "0123456789ABCDEFGHJKMNPQRSTVWXYZ";

function randomHex(bytes) {
  return [...crypto.getRandomValues(new Uint8Array(bytes))].map((b) => b.toString(16).padStart(2, "0")).join("");
}

function newId() {
  const letters = [...crypto.getRandomValues(new Uint8Array(16))].map((b) => ID_LETTERS[b % 32]).join("");
  return "PJ-" + letters.match(/.{4}/g).join("-");
}

/** An ID as the launcher writes it, from one without its dashes. */
function writtenId(id) {
  return "PJ-" + id.slice(2).match(/.{4}/g).join("-");
}

/** Which Google account has which launcher ID. One object for everybody. Google's number for the account is kept only as a
 * hash, and the ID closed with a key that only that number gives: what is here tells nobody's ID. */
export class Accounts {
  constructor(state) {
    this.state = state;
    this.storage = state.storage;
  }

  async fetch(request) {
    const body = await request.json();
    const answer = await this.state.blockConcurrencyWhile(() => this[{ begin: "begin", bind: "bind", finish: "finish" }[body.op]](body));
    return Response.json(answer);
  }

  async begin({ state, ticket, id }) {
    await this.storage.put("s:" + state, { ticket, id, until: Date.now() + SIGN_IN_LIFE });
    await this.storage.setAlarm(Date.now() + SIGN_IN_LIFE + 60 * 1000);
    return { ok: true };
  }

  key(sub) {
    return crypto.subtle
      .digest("SHA-256", new TextEncoder().encode("pojarush-id:" + sub))
      .then((raw) => crypto.subtle.importKey("raw", raw, "AES-GCM", false, ["encrypt", "decrypt"]));
  }

  /** The sign-in [state] is of the account [sub]: gives the code the browser takes back to the launcher. */
  async bind({ state, sub }) {
    const asked = await this.storage.get("s:" + state);
    if (!asked || asked.account || Date.now() > asked.until) return {};
    const account = "g:" + (await sha256hex("google:" + sub));
    const key = await this.key(sub);
    const kept = await this.storage.get(account);
    let id;
    if (kept) {
      const open = await crypto.subtle.decrypt({ name: "AES-GCM", iv: base64ToBytes(kept.iv) }, key, base64ToBytes(kept.id));
      id = new TextDecoder().decode(open);
    } else {
      // The launcher keeps the ID it has, unless that one is already another account's.
      id = writtenId(asked.id);
      if (await this.storage.get("i:" + (await idHash(normalizeId(id))))) id = newId();
      const iv = crypto.getRandomValues(new Uint8Array(12));
      const closed = await crypto.subtle.encrypt({ name: "AES-GCM", iv }, key, new TextEncoder().encode(id));
      await this.storage.put({
        [account]: { iv: bytesToBase64(iv), id: bytesToBase64(new Uint8Array(closed)) },
        ["i:" + (await idHash(normalizeId(id)))]: account,
      });
    }
    const code = randomHex(16);
    await this.storage.put("s:" + state, { ...asked, id, account, code: await sha256hex("back:" + code) });
    return { code };
  }

  /** Whoever began the sign-in, and has what its browser was given, gets the ID once. */
  async finish({ state, ticket, code }) {
    const asked = await this.storage.get("s:" + state);
    if (!asked || !asked.account || Date.now() > asked.until) return {};
    if (asked.ticket !== ticket || asked.code !== (await sha256hex("back:" + code))) return {};
    await this.storage.delete("s:" + state);
    return { id: asked.id };
  }

  async alarm() {
    const now = Date.now();
    let next = 0;
    for (const [key, asked] of await this.storage.list({ prefix: "s:" })) {
      if (asked.until <= now) await this.storage.delete(key);
      else next = Math.max(next, asked.until);
    }
    if (next) await this.storage.setAlarm(next + 60 * 1000);
  }
}

export default {
  async fetch(request, env, ctx) {
    const url = new URL(request.url);
    try {
      if (request.method === "GET" && url.pathname === "/") {
        return json({
          ok: true,
          service: "pojarush-backend",
          reports: Boolean(env.DISCORD_REPORTS_WEBHOOK),
          donors: Boolean(env.DONORS_TOKEN),
          messages: canTalk(env),
          players: Boolean(env.PLAYERS),
          google: canSignIn(env),
        });
      }
      if (request.method === "POST" && url.pathname === "/report") return await createReport(request, env);
      const file = url.pathname.match(/^\/report\/(\d{5,25}|-)\/file$/);
      if (request.method === "POST" && file) return await addFile(request, env, ctx, file[1], url);
      if (request.method === "POST" && url.pathname === "/inbox") return await readInbox(request, env);
      if (request.method === "POST" && url.pathname === "/reply") return await sendReply(request, env);
      if (request.method === "POST" && url.pathname === "/players") return await findPlayers(request, env);
      if (request.method === "POST" && url.pathname === "/players/me") return await enterPlayer(request, env);
      const texture = url.pathname.match(/^\/textures\/([0-9a-f]{40})(?:\.png)?$/);
      if (request.method === "GET" && texture) return await sendTexture(request, env, ctx, texture[1]);
      if (request.method === "POST" && url.pathname === "/google/begin") return await beginGoogle(request, env, url);
      if (request.method === "GET" && url.pathname === "/google/back") return await backFromGoogle(request, env, url);
      if (request.method === "POST" && url.pathname === "/google/finish") return await finishGoogle(request, env);
      if (request.method === "POST" && url.pathname === "/donor") return await publishDonor(request, env);
      if (request.method === "POST" && url.pathname === "/dev/code") return await sendCode(request, env);
      if (request.method === "POST" && url.pathname === "/dev/login") return await developerLogin(request, env);
      if (request.method === "POST" && url.pathname === "/dev/grant") return await grantDonation(request, env);
      if (request.method === "POST" && url.pathname === "/dev/message") return await sendMessage(request, env);
      return json({ error: "not found" }, 404);
    } catch (e) {
      return json({ error: String((e && e.message) || e) }, 500);
    }
  },
};

function json(data, status = 200) {
  return new Response(JSON.stringify(data), {
    status,
    headers: { "content-type": "application/json; charset=utf-8" },
  });
}

function limited(request, bucket, max, windowMs) {
  const key = bucket + ":" + (request.headers.get("cf-connecting-ip") || "?");
  const now = Date.now();
  const recent = (hits.get(key) || []).filter((t) => now - t < windowMs);
  if (recent.length >= max) return true;
  recent.push(now);
  if (hits.size > 5000) hits.clear();
  hits.set(key, recent);
  return false;
}

async function readJson(request, max) {
  const length = Number(request.headers.get("content-length") || 0);
  if (length > max) throw new Error("too large");
  const text = await request.text();
  if (text.length > max) throw new Error("too large");
  return JSON.parse(text);
}

function line(value, max) {
  if (typeof value !== "string") return "";
  const text = value.replace(/[\u0000-\u001f\u007f]/g, " ").replace(/\s+/g, " ").trim();
  return [...text].slice(0, max).join("").trim();
}

function block(value, max) {
  if (typeof value !== "string") return "";
  const text = value.replace(/\r/g, "").replace(/[\u0000-\u0008\u000b-\u001f\u007f]/g, "");
  return [...text].slice(0, max).join("").trim();
}

function normalizeId(raw) {
  return String(raw || "")
    .toUpperCase()
    .replace(/O/g, "0")
    .replace(/[IL]/g, "1")
    .replace(/[^0-9A-Z]/g, "");
}

async function sha256hex(text) {
  const digest = await crypto.subtle.digest("SHA-256", new TextEncoder().encode(text));
  return [...new Uint8Array(digest)].map((b) => b.toString(16).padStart(2, "0")).join("");
}

function bytesToBase64(bytes) {
  let binary = "";
  for (let i = 0; i < bytes.length; i += 0x8000) {
    binary += String.fromCharCode.apply(null, bytes.subarray(i, i + 0x8000));
  }
  return btoa(binary);
}

function base64ToBytes(text) {
  const binary = atob(String(text).replace(/\s/g, ""));
  const bytes = new Uint8Array(binary.length);
  for (let i = 0; i < binary.length; i++) bytes[i] = binary.charCodeAt(i);
  return bytes;
}

function iso(ms) {
  return new Date(ms).toISOString().replace(/\.\d{3}Z$/, "Z");
}

function addMonth(ms) {
  const local = new Date(ms + BRASILIA);
  const year = local.getUTCFullYear();
  const month = local.getUTCMonth();
  const last = new Date(Date.UTC(year, month + 2, 0)).getUTCDate();
  const target = Date.UTC(
    year,
    month + 1,
    Math.min(local.getUTCDate(), last),
    local.getUTCHours(),
    local.getUTCMinutes(),
    local.getUTCSeconds(),
  );
  return target - BRASILIA;
}

function slug(name) {
  const text = name
    .normalize("NFKD")
    .replace(/[̀-ͯ]/g, "")
    .toLowerCase()
    .replace(/[^a-z0-9]+/g, "-")
    .replace(/^-+|-+$/g, "")
    .slice(0, 24);
  return text || "donor";
}

function pngSize(bytes) {
  const signature = [0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a];
  if (bytes.length < 24 || signature.some((b, i) => bytes[i] !== b)) return null;
  if (String.fromCharCode(bytes[12], bytes[13], bytes[14], bytes[15]) !== "IHDR") return null;
  const read = (at) => ((bytes[at] << 24) | (bytes[at + 1] << 16) | (bytes[at + 2] << 8) | bytes[at + 3]) >>> 0;
  return { width: read(16), height: read(20) };
}

async function discordJson(hook, payload) {
  const url = new URL(hook);
  url.searchParams.set("wait", "true");
  let res;
  for (let attempt = 0; attempt < 3; attempt++) {
    res = await fetch(url, {
      method: "POST",
      headers: { "content-type": "application/json" },
      body: JSON.stringify(payload),
    });
    if (res.status !== 429) return res;
    const wait = Number((await res.json().catch(() => ({}))).retry_after) || 1;
    await new Promise((resolve) => setTimeout(resolve, Math.min(wait, 5) * 1000));
  }
  return res;
}

async function limitCall(env, key, body) {
  const stub = env.REPORT_LIMIT.get(env.REPORT_LIMIT.idFromName(key));
  const res = await stub.fetch("https://limit/", { method: "POST", body: JSON.stringify(body) });
  return res.json();
}

/** Counts a report against its launcher ID and, more loosely, its connection (a family or a mobile
 * carrier shares one), apart for each [what]. Gives what `forget` needs, or when the next report may
 * be sent. A failing counter never keeps a report back. */
async function countReport(request, env, id, what) {
  if (!env.REPORT_LIMIT) return { taken: [] };
  const most = PER_DAY[what];
  const bucket = what ? ":" + what : "";
  const keys = [];
  if (id) keys.push([await sha256hex("id:" + id + bucket), most]);
  const ip = request.headers.get("cf-connecting-ip");
  if (ip) keys.push([await sha256hex("ip:" + ip + bucket), id ? most * 4 : most]);
  const taken = [];
  try {
    for (const [key, max] of keys) {
      const answer = await limitCall(env, key, { max });
      if (!answer.ok) {
        await forget(env, taken);
        return { taken: [], next: answer.next };
      }
      taken.push([key, answer.at]);
    }
  } catch (e) {
    console.error("report limit: " + e);
  }
  return { taken };
}

async function forget(env, taken) {
  for (const [key, at] of taken) await limitCall(env, key, { undo: at }).catch(() => {});
}

async function createReport(request, env) {
  const hook = env.DISCORD_REPORTS_WEBHOOK;
  if (!hook) return json({ error: "reports are not set up yet" }, 503);
  let body;
  try {
    body = await readJson(request, 64 * 1024);
  } catch {
    return json({ error: "bad request" }, 400);
  }
  const id = normalizeId(body.id).slice(0, 32);
  const owner = (await sha256hex(id)) === OWNER;
  if (!owner && limited(request, "report", 24, 3600 * 1000)) return json({ error: "too many reports, try again in an hour" }, 403);
  const text = block(body.text, 3500);
  if ([...text].length < 10) return json({ error: "the description is too short" }, 400);
  const what = body.kind === "suggestion" ? "suggestion" : body.area === "rust" || body.area === "java" || body.area === "general" ? body.area : "";
  const count = owner ? { taken: [] } : await countReport(request, env, id, what);
  if (count.next) {
    return json(
      {
        error:
          `You already sent ${PER_DAY[what]} of these today. Please wait for a new version to come out: reporting again and again gets in the way and delays the next update.`,
        code: "daily_limit",
        next: count.next,
      },
      403,
    );
  }
  let sent = false;
  try {
    const answer = await postReport(env, hook, body, text);
    sent = answer.ok;
    return answer;
  } finally {
    if (!sent) await forget(env, count.taken);
  }
}

async function postReport(env, hook, body, text) {
  const player = line(body.player, 32);
  const photos = Math.max(0, Math.min(5, Number(body.photos) || 0));
  const videos = Math.max(0, Math.min(5, Number(body.videos) || (body.video === true ? 1 : 0)));
  const suggestion = body.kind === "suggestion";
  const about = line(body.about, 80);
  const attachments = suggestion ? "" : ["logs", photos ? `${photos} photo(s)` : "", videos ? `${videos} video(s)` : ""].filter(Boolean).join(", ");
  const embed = {
    title: suggestion ? "Suggestion" : "Problem report",
    description: text,
    color: 0x57197f,
    fields: [
      { name: "Launcher ID", value: "`" + (line(body.id, 32) || "?") + "`", inline: true },
      { name: "Pojarush", value: `${line(body.version, 32) || "?"} (${line(body.abi, 16) || "?"})`, inline: true },
      { name: "Account", value: [player, line(body.account, 16)].filter(Boolean).join(" · ") || "?", inline: true },
      about ? { name: "About", value: about, inline: true } : null,
      { name: "Device", value: line(body.device, 200) || "?", inline: false },
      attachments ? { name: "Attachments", value: attachments, inline: false } : null,
    ].filter(Boolean),
    timestamp: new Date().toISOString(),
  };
  const title = [suggestion ? "💡" : "", player, line(text, 80)].filter(Boolean).join(" · ").slice(0, 100) || "Report";
  const payload = { thread_name: title, embeds: [embed], allowed_mentions: { parse: [] } };
  let res = await discordJson(hook, payload);
  if (res.status === 400) {
    const detail = await res.text();
    if (/thread|forum/i.test(detail)) {
      delete payload.thread_name;
      res = await discordJson(hook, payload);
      if (res.ok) return json({ thread: "-" });
    }
    return json({ error: "discord: " + detail.slice(0, 200) }, 502);
  }
  if (!res.ok) return json({ error: "discord " + res.status }, 502);
  const message = await res.json();
  const thread = message.channel_id ? String(message.channel_id) : "-";
  const id = normalizeId(body.id).slice(0, 32);
  if (id && thread !== "-" && canTalk(env)) {
    await inboxCall(env, { op: "add", thread, hash: await idHash(id) }).catch((e) => console.error("inbox: " + e));
  }
  return json({ thread });
}

function canSignIn(env) {
  return Boolean(env.ACCOUNTS && env.GOOGLE_CLIENT_ID && env.GOOGLE_CLIENT_SECRET);
}

async function accountsCall(env, body) {
  const stub = env.ACCOUNTS.get(env.ACCOUNTS.idFromName("google"));
  const res = await stub.fetch("https://accounts/", { method: "POST", body: JSON.stringify(body) });
  return res.json();
}

/** The page of Google's to sign in at, for a launcher that keeps what `finish` asks for. It asks Google only who the
 * account is, by a number: neither its e-mail nor its name. */
async function beginGoogle(request, env, url) {
  if (!canSignIn(env)) return json({ error: "signing in is not set up yet" }, 503);
  if (limited(request, "google", 20, 3600 * 1000)) return json({ error: "too many tries, try again in an hour" }, 403);
  const body = await readJson(request, 4096).catch(() => ({}));
  const id = normalizeId(body.id);
  if (!/^PJ[0-9A-Z]{16}$/.test(id)) return json({ error: "bad id" }, 400);
  const state = randomHex(24);
  const ticket = randomHex(32);
  await accountsCall(env, { op: "begin", state, ticket: await sha256hex("ticket:" + ticket), id });
  const page = new URL("https://accounts.google.com/o/oauth2/v2/auth");
  page.search = new URLSearchParams({
    client_id: env.GOOGLE_CLIENT_ID,
    redirect_uri: url.origin + "/google/back",
    response_type: "code",
    scope: "openid",
    state,
    prompt: "select_account",
  }).toString();
  return json({ url: page.toString(), state, ticket });
}

async function backFromGoogle(request, env, url) {
  if (!canSignIn(env) || limited(request, "back", 40, 3600 * 1000)) return backPage("");
  const state = String(url.searchParams.get("state") || "");
  const code = String(url.searchParams.get("code") || "");
  if (!/^[0-9a-f]{48}$/.test(state) || !code) return backPage("");
  const res = await fetch("https://oauth2.googleapis.com/token", {
    method: "POST",
    headers: { "content-type": "application/x-www-form-urlencoded" },
    body: new URLSearchParams({
      code,
      client_id: env.GOOGLE_CLIENT_ID,
      client_secret: env.GOOGLE_CLIENT_SECRET,
      redirect_uri: url.origin + "/google/back",
      grant_type: "authorization_code",
    }),
  });
  if (!res.ok) return backPage("");
  // It comes from Google itself, over HTTPS: its signature needs no check.
  const said = JSON.parse(new TextDecoder().decode(base64ToBytes(String((await res.json()).id_token || "").split(".")[1].replace(/-/g, "+").replace(/_/g, "/"))));
  const google = said.iss === "https://accounts.google.com" || said.iss === "accounts.google.com";
  if (!google || said.aud !== env.GOOGLE_CLIENT_ID || !said.sub || said.exp * 1000 < Date.now()) return backPage("");
  const { code: back } = await accountsCall(env, { op: "bind", state, sub: String(said.sub) });
  return backPage(back ? `?s=${state}&c=${back}` : "");
}

/** Takes the browser back to the launcher, by itself or with the button. */
function backPage(answer) {
  const link = `intent://google-login${answer}#Intent;scheme=pojarush;package=com.wanderstest3.pojarush;end`;
  const html = `<!doctype html><html><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>Pojarush</title>
<style>body{margin:0;min-height:100vh;display:flex;flex-direction:column;align-items:center;justify-content:center;gap:24px;background:#120a1c;color:#fff;font:18px system-ui,sans-serif;text-align:center}
a{background:#57197f;color:#fff;text-decoration:none;padding:14px 28px;border-radius:14px;font-weight:700}</style></head>
<body><h1>Pojarush</h1><a href="${link}">${answer ? "Open Pojarush" : "It didn't work. Back to Pojarush"}</a>${answer ? `<script>location.replace(${JSON.stringify(link)})</script>` : ""}</body></html>`;
  return new Response(html, {
    status: answer ? 200 : 400,
    headers: { "content-type": "text/html; charset=utf-8", "cache-control": "no-store", "referrer-policy": "no-referrer", "x-frame-options": "DENY" },
  });
}

async function finishGoogle(request, env) {
  if (!canSignIn(env)) return json({ error: "signing in is not set up yet" }, 503);
  if (limited(request, "google", 20, 3600 * 1000)) return json({ error: "too many tries, try again in an hour" }, 403);
  const body = await readJson(request, 4096).catch(() => ({}));
  const { id } = await accountsCall(env, {
    op: "finish",
    state: String(body.state || ""),
    ticket: await sha256hex("ticket:" + String(body.ticket || "")),
    code: String(body.code || ""),
  });
  return id ? json({ id }) : json({ error: "this sign-in is no longer valid, try again" }, 403);
}

function canTalk(env) {
  return Boolean(env.INBOX && env.DISCORD_BOT_TOKEN && env.DISCORD_REPORTS_WEBHOOK);
}

async function inboxCall(env, body) {
  const stub = env.INBOX.get(env.INBOX.idFromName("forum"));
  const res = await stub.fetch("https://inbox/", { method: "POST", body: JSON.stringify(body) });
  return res.json();
}

function snowflake(value) {
  return /^\d{5,25}$/.test(String(value || "")) ? String(value) : "";
}

/** What was written to a launcher: the messages that start with "!" in the posts about it, by the
 * server's owner, one of `MESSAGE_AUTHORS` or the bot itself. Nobody else's reach a player. */
async function readInbox(request, env) {
  if (!canTalk(env)) return json({ error: "messages are not set up yet" }, 503);
  if (limited(request, "inbox", 120, 3600 * 1000)) return json({ error: "too many tries, try again in an hour" }, 403);
  let body;
  try {
    body = await readJson(request, 4096);
  } catch {
    return json({ error: "bad request" }, 400);
  }
  const id = normalizeId(body.id);
  if (!/^PJ[0-9A-Z]{16}$/.test(id)) return json({ error: "bad id" }, 400);
  const after = snowflake(body.after);
  const { threads, owner, bot, said: direct = [] } = await inboxCall(env, { op: "threads", hash: await idHash(id) });
  const authors = new Set([owner, bot, ...String(env.MESSAGE_AUTHORS || "").split(/[\s,]+/)].filter(Boolean));
  const messages = direct.filter((m) => !after || BigInt(m.id) > BigInt(after));
  for (const thread of threads) {
    const found = await discordGet(env, `/channels/${thread}/messages?limit=100` + (after ? "&after=" + after : ""));
    if (!found) {
      await inboxCall(env, { op: "drop", thread });
      continue;
    }
    for (const m of found) {
      const text = String(m.content || "").trim();
      if (m.webhook_id || !m.author || !authors.has(String(m.author.id)) || !text.startsWith("!")) continue;
      if (m.author.bot && String(m.author.id) !== bot) continue;
      const said = block(text.slice(1), 2000);
      if (said) messages.push({ id: String(m.id), thread, text: said, time: Date.parse(m.timestamp) || 0 });
    }
  }
  messages.sort((a, b) => (BigInt(a.id) < BigInt(b.id) ? -1 : 1));
  return json({ messages: messages.slice(-50) });
}

/** A player's answer, into the post it is about. */
async function sendReply(request, env) {
  if (!canTalk(env)) return json({ error: "messages are not set up yet" }, 503);
  if (limited(request, "reply", 30, 3600 * 1000)) return json({ error: "too many tries, try again in an hour" }, 403);
  let body;
  try {
    body = await readJson(request, 16 * 1024);
  } catch {
    return json({ error: "bad request" }, 400);
  }
  const text = block(body.text, 1800);
  const thread = snowflake(body.thread);
  const id = normalizeId(body.id);
  if (!text || !thread || !/^PJ[0-9A-Z]{16}$/.test(id)) return json({ error: "bad request" }, 400);
  const hash = await idHash(id);
  const { threads } = await inboxCall(env, { op: "threads", hash });
  if (!threads.includes(thread)) return json({ error: "not found" }, 404);
  if (env.REPORT_LIMIT) {
    const count = await limitCall(env, "reply:" + hash, { max: REPLIES_PER_DAY }).catch(() => ({ ok: true }));
    if (!count.ok) return json({ error: "too many answers today", code: "daily_limit", next: count.next }, 403);
  }
  const hook = new URL(env.DISCORD_REPORTS_WEBHOOK);
  hook.searchParams.set("thread_id", thread);
  const embed = {
    title: "The player answered",
    description: text,
    color: 0x57197f,
    footer: { text: [line(body.player, 32), line(body.version, 32)].filter(Boolean).join(" · ") || "?" },
    timestamp: new Date().toISOString(),
  };
  const res = await discordJson(hook, { embeds: [embed], allowed_mentions: { parse: [] } });
  if (!res.ok) return json({ error: "discord " + res.status }, 502);
  return json({ ok: true });
}

async function addFile(request, env, ctx, thread, url) {
  const hook = env.DISCORD_REPORTS_WEBHOOK;
  if (!hook) return json({ error: "reports are not set up yet" }, 503);
  if (limited(request, "file", 60, 3600 * 1000)) return json({ error: "too many files, try again in an hour" }, 403);
  const name = String(url.searchParams.get("name") || "");
  const ext = name.includes(".") ? name.split(".").pop().toLowerCase() : "";
  if (!/^[A-Za-z0-9._-]{1,64}$/.test(name) || !TYPES[ext]) return json({ error: "bad file name" }, 400);
  const limit = (Number(env.FILE_LIMIT_MB) || 20) * MB;
  const length = Number(request.headers.get("content-length"));
  if (!Number.isFinite(length) || length <= 0) return json({ error: "content-length needed" }, 411);
  if (length > limit) return json({ error: "too large", limit }, 413);
  if (!request.body) return json({ error: "empty file" }, 400);

  const boundary = "pojarush" + crypto.randomUUID().replace(/-/g, "");
  const encoder = new TextEncoder();
  const payload = JSON.stringify({ allowed_mentions: { parse: [] }, attachments: [{ id: 0, filename: name }] });
  const head = encoder.encode(
    `--${boundary}\r\nContent-Disposition: form-data; name="payload_json"\r\nContent-Type: application/json\r\n\r\n${payload}\r\n` +
      `--${boundary}\r\nContent-Disposition: form-data; name="files[0]"; filename="${name}"\r\nContent-Type: ${TYPES[ext]}\r\n\r\n`,
  );
  const tail = encoder.encode(`\r\n--${boundary}--\r\n`);
  const stream = new FixedLengthStream(head.length + length + tail.length);
  const pump = (async () => {
    let writer = stream.writable.getWriter();
    await writer.write(head);
    writer.releaseLock();
    await request.body.pipeTo(stream.writable, { preventClose: true });
    writer = stream.writable.getWriter();
    await writer.write(tail);
    await writer.close();
  })();
  ctx.waitUntil(pump.catch(() => {}));

  const target = new URL(hook);
  target.searchParams.set("wait", "true");
  if (thread !== "-") target.searchParams.set("thread_id", thread);
  const res = await fetch(target, {
    method: "POST",
    headers: { "content-type": `multipart/form-data; boundary=${boundary}` },
    body: stream.readable,
  });
  if (res.ok) return json({ ok: true });
  if (res.status === 413) return json({ error: "too large" }, 413);
  if (res.status === 429) {
    const wait = Number((await res.json().catch(() => ({}))).retry_after) || 2;
    return json({ error: "slow down", retry_after: wait }, 429);
  }
  return json({ error: "discord " + res.status }, 502);
}

function github(env) {
  const api = env.GITHUB_API || GITHUB;
  const repo = env.DATA_REPO || "WandersTest3/Pojarush_Test3";
  const branch = env.DATA_BRANCH || "donors";
  const headers = {
    authorization: "Bearer " + env.DONORS_TOKEN,
    accept: "application/vnd.github+json",
    "user-agent": "pojarush-backend",
    "x-github-api-version": "2022-11-28",
  };
  return {
    async get(path) {
      const res = await fetch(`${api}/repos/${repo}/contents/${path}?ref=${encodeURIComponent(branch)}`, { headers });
      if (res.status === 404) return null;
      if (!res.ok) throw new Error("github " + res.status);
      const data = await res.json();
      return { sha: data.sha, text: new TextDecoder().decode(base64ToBytes(data.content)) };
    },
    async put(path, base64, sha, message) {
      return fetch(`${api}/repos/${repo}/contents/${path}`, {
        method: "PUT",
        headers: { ...headers, "content-type": "application/json" },
        body: JSON.stringify(sha ? { message, content: base64, sha, branch } : { message, content: base64, branch }),
      });
    },
  };
}

async function githubError(res) {
  const detail = String((await res.json().catch(() => ({}))).message || "").slice(0, 120);
  if (res.status === 401 || res.status === 403) {
    return `github ${res.status}: the donations token cannot write to the repository (DONORS_TOKEN needs Contents: Read and write)` + (detail ? ` [${detail}]` : "");
  }
  return `github ${res.status}` + (detail ? `: ${detail}` : "");
}

function utf8Base64(text) {
  return bytesToBase64(new TextEncoder().encode(text));
}

async function update(gh, path, empty, change, message) {
  for (let attempt = 0; attempt < 4; attempt++) {
    const file = await gh.get(path);
    const data = file ? JSON.parse(file.text) : empty();
    const result = change(data);
    if (result !== undefined) return result;
    const res = await gh.put(path, utf8Base64(JSON.stringify(data, null, 2) + "\n"), file && file.sha, message);
    if (res.ok) return undefined;
    if (res.status !== 409 && res.status !== 422) throw new Error(await githubError(res));
  }
  throw new Error("github is busy, try again");
}

async function publishDonor(request, env) {
  if (!env.DONORS_TOKEN) return json({ error: "donations are not set up yet" }, 503);
  if (limited(request, "donor", 10, 3600 * 1000)) return json({ error: "too many tries, try again in an hour" }, 403);
  let body;
  try {
    body = await readJson(request, 400 * 1024);
  } catch {
    return json({ error: "bad request" }, 400);
  }
  const id = normalizeId(body.id);
  if (id.length < 10 || id.length > 32) return json({ error: "invalid launcher ID" }, 400);
  const name = line(body.name, 16);
  if (!name) return json({ error: "write a name" }, 400);
  const message = line(body.message, 32);
  if (!message) return json({ error: "write a message" }, 400);
  let png;
  try {
    png = base64ToBytes(body.skin || "");
  } catch {
    return json({ error: "the skin is not a PNG" }, 400);
  }
  const size = pngSize(png);
  const okSize = size && [64, 128, 256].includes(size.width) && (size.height === size.width || size.height * 2 === size.width);
  if (!okSize || png.length > 128 * 1024) return json({ error: "the skin must be a 64x64 or 64x32 PNG" }, 400);

  const hash = await sha256hex(id);
  const gh = github(env);
  const grantsFile = await gh.get("grants.json");
  const grants = grantsFile ? JSON.parse(grantsFile.text).grants || [] : [];
  const donorsFile = await gh.get("donors.json");
  const used = new Set(((donorsFile ? JSON.parse(donorsFile.text).donors : []) || []).map((d) => d.grant).filter(Boolean));
  const mine = grants.filter((g) => g.hash === hash);
  const grant = mine.find((g) => !g.claimed && !used.has(g.id));
  if (!grant) {
    return mine.length
      ? json({ error: "this donation's card was already published" }, 409)
      : json({ error: "no donation found for this launcher ID" }, 404);
  }

  const now = Date.now();
  const day = iso(now).slice(0, 10).replace(/-/g, "");
  const skin = `skins/${hash.slice(0, 12)}-${now.toString(36)}.png`;
  const stored = await gh.put(skin, bytesToBase64(png), null, `Donor skin: ${name}`);
  if (!stored.ok) throw new Error(await githubError(stored));
  const entry = {
    id: `${slug(name)}-${day}`,
    grant: grant.id,
    name,
    message,
    amountUsd: Number(grant.amountUsd) || 0,
    amount: grant.amount || "",
    ...(Number(grant.amountBrl) > 0 ? { amountBrl: Number(grant.amountBrl) } : {}),
    skin,
    slim: body.slim === true,
    start: iso(now),
    end: iso(addMonth(now)),
  };
  const taken = await update(
    gh,
    "donors.json",
    () => ({ donors: [] }),
    (data) => {
      data.donors = data.donors || [];
      if (data.donors.some((d) => d.grant === grant.id)) return json({ error: "this donation's card was already published" }, 409);
      data.donors.push(entry);
      return undefined;
    },
    `Donor card: ${name}`,
  );
  if (taken) return taken;
  await update(
    gh,
    "grants.json",
    () => ({ grants: [] }),
    (data) => {
      const g = (data.grants || []).find((x) => x.id === grant.id);
      if (!g || g.claimed) return null;
      g.claimed = entry.start;
      return undefined;
    },
    `Grant claimed: ${grant.id}`,
  ).catch(() => {});

  if (env.DISCORD_DONORS_WEBHOOK) {
    await discordJson(env.DISCORD_DONORS_WEBHOOK, {
      content: `💜 **${name}** published a card: “${message}” (US$ ${entry.amountUsd.toFixed(2)}, until ${entry.end.slice(0, 10)})`,
      allowed_mentions: { parse: [] },
    }).catch(() => {});
  }
  return json({ donor: entry });
}

function players(env) {
  return env.PLAYERS.get(env.PLAYERS.idFromName("players"));
}

async function playersCall(env, body) {
  return (await players(env).fetch("https://players/", { method: "POST", body: JSON.stringify(body) })).json();
}

/** Which of the [names] of a server's list play with Pojarush, and what they look like. With `me`, the launcher of `id`
 * says at the same time that this player of its is in the game. Anyone may ask, without `me` and `id`: Cryogenic
 * Launcher, for example. */
async function findPlayers(request, env) {
  if (!env.PLAYERS) return json({ error: "not set up yet" }, 503);
  if (limited(request, "players", 600, 3600 * 1000)) return json({ error: "too many tries, try again in an hour" }, 429);
  const body = await readJson(request, 16 * 1024).catch(() => null);
  if (!body || !Array.isArray(body.names)) return json({ error: "bad request" }, 400);
  const names = body.names
    .slice(0, 100)
    .map((one) => (Array.isArray(one) ? one : [one, ""]))
    .map(([name, uuid]) => [String(name), String(uuid || "").replace(/-/g, "").toLowerCase()])
    .filter(([name]) => PLAYER_NAME.test(name));
  const id = normalizeId(body.id);
  const me = /^PJ[0-9A-Z]{16}$/.test(id) && PLAYER_NAME.test(String(body.me || "")) ? String(body.me) : "";
  const found = await playersCall(env, { op: "find", names, me, owner: me ? await idHash(id) : "", playing: body.playing !== false });
  if (body.text !== true) return json(found);
  // A line for each, which the game's side reads without a JSON library.
  const lines = Object.entries(found.players).map(([name, one]) => [name, one.playing ? 1 : 0, one.skin, one.cape, one.slim ? 1 : 0].join("\t") + "\n");
  return new Response(lines.join(""), { headers: { "content-type": "text/plain; charset=utf-8", "access-control-allow-origin": "*" } });
}

/** Whether a Microsoft or Ely.by account is who it says: its launcher joined a server that doesn't exist, of a name only
 * it knows, and Mojang or Ely.by tells who did. No password or token comes here. */
async function rankOf(body, name, uuid) {
  const proof = String(body.proof || "");
  const site = { ms: "https://sessionserver.mojang.com/session/minecraft", ely: "https://authserver.ely.by/session" }[body.kind];
  if (!site || !/^[0-9a-f]{32,40}$/.test(proof)) return 0;
  try {
    const res = await fetch(`${site}/hasJoined?username=${encodeURIComponent(name)}&serverId=${proof}`, { headers: { "user-agent": "pojarush-backend" } });
    if (res.status !== 200) return 0;
    const who = await res.json();
    return who.name === name && String(who.id).replace(/-/g, "").toLowerCase() === uuid ? RANK[body.kind] : 0;
  } catch (e) {
    console.error("account: " + e);
    return 0;
  }
}

/** A launcher's player as the others see it, or with `off` nothing of that launcher's any more. */
async function enterPlayer(request, env) {
  if (!env.PLAYERS) return json({ error: "not set up yet" }, 503);
  if (limited(request, "player", 60, 3600 * 1000)) return json({ error: "too many tries, try again in an hour" }, 429);
  const body = await readJson(request, 400 * 1024).catch(() => null);
  if (!body) return json({ error: "bad request" }, 400);
  const id = normalizeId(body.id);
  if (!/^PJ[0-9A-Z]{16}$/.test(id)) return json({ error: "bad id" }, 400);
  const owner = await idHash(id);
  if (body.off === true) return json(await playersCall(env, { op: "leave", owner }));
  const name = String(body.name || "");
  if (!PLAYER_NAME.test(name)) return json({ error: "bad name" }, 400);
  for (const [what, sizes] of [["skin", [[64, 64], [64, 32]]], ["cape", [[64, 32], [128, 64], [256, 128], [512, 256]]]]) {
    if (!body[what]) continue;
    let png = null;
    try {
      png = base64ToBytes(body[what]);
    } catch {}
    const size = png && pngSize(png);
    if (!size || png.length > 96 * 1024 || !sizes.some(([w, h]) => w === size.width && h === size.height)) return json({ error: `the ${what} must be a small PNG` }, 400);
  }
  if (env.REPORT_LIMIT) {
    const count = await limitCall(env, "player:" + owner, { max: CHANGES_PER_DAY }).catch(() => ({ ok: true }));
    if (!count.ok) return json({ error: "too many changes today", code: "daily_limit", next: count.next }, 429);
  }
  const uuid = String(body.uuid || "").replace(/-/g, "").toLowerCase();
  const answer = await playersCall(env, {
    op: "enter", owner, name, uuid: /^[0-9a-f]{32}$/.test(uuid) ? uuid : "", rank: (await sha256hex(id)) === OWNER ? RANK.owner : await rankOf(body, name, uuid),
    skin: body.skin || "", cape: body.cape || "", slim: body.slim === true,
  });
  return answer.taken ? json({ error: "another launcher uses this name", code: "name_taken" }, 409) : json(answer);
}

async function sendTexture(request, env, ctx, hash) {
  if (!env.PLAYERS) return json({ error: "not set up yet" }, 503);
  const cache = typeof caches === "undefined" ? null : caches.default;
  const known = cache && (await cache.match(request));
  if (known) return known;
  const found = await players(env).fetch("https://players/" + hash);
  if (!found.ok) return json({ error: "not found" }, 404);
  const res = new Response(await found.arrayBuffer(), { headers: { "content-type": "image/png", "cache-control": "public, max-age=31536000, immutable" } });
  if (cache) ctx.waitUntil(cache.put(request, res.clone()));
  return res;
}

async function ownerCall(env, body) {
  const stub = env.INBOX.get(env.INBOX.idFromName("owner"));
  const res = await stub.fetch("https://inbox/", { method: "POST", body: JSON.stringify(body) });
  return res.json();
}

/** The body of a request for the developer window, or null when it doesn't come from the owner's launcher. */
async function developer(request, env, bytes = 4096) {
  if (!env.INBOX || !env.DISCORD_REPORTS_WEBHOOK) return null;
  if (limited(request, "dev", 30, 3600 * 1000)) return null;
  const body = await readJson(request, bytes).catch(() => null);
  return body && (await sha256hex(normalizeId(body.id))) === OWNER ? body : null;
}

/** An ID alone opens nothing: a code goes to the report forum, which only the server's owner reads. */
async function sendCode(request, env) {
  if (!(await developer(request, env))) return json({ error: "not found" }, 404);
  const { code, thread } = await ownerCall(env, { op: "newCode" });
  if (!code) return json({ error: "too many codes, try again in an hour" }, 403);
  const text = { content: `Developer window code: **${code}** (10 minutes). If you didn't ask for it, ignore it.`, allowed_mentions: { parse: [] } };
  if (thread) {
    const hook = new URL(env.DISCORD_REPORTS_WEBHOOK);
    hook.searchParams.set("thread_id", thread);
    if ((await discordJson(hook, text)).ok) return json({ ok: true });
  }
  const res = await discordJson(env.DISCORD_REPORTS_WEBHOOK, { ...text, thread_name: "🔑 Developer window" });
  if (!res.ok) return json({ error: "discord " + res.status }, 502);
  const message = await res.json();
  if (message.channel_id) await ownerCall(env, { op: "codeThread", thread: String(message.channel_id) });
  return json({ ok: true });
}

async function developerLogin(request, env) {
  const body = await developer(request, env);
  if (!body) return json({ error: "not found" }, 404);
  const answer = await ownerCall(env, { op: "login", code: String(body.code || "").replace(/\D/g, "") });
  return answer.ok ? json({ token: answer.token }) : json({ error: "wrong or expired code" }, 403);
}

async function sendMessage(request, env) {
  const body = await developer(request, env, 16 * 1024);
  if (!body) return json({ error: "not found" }, 404);
  if (!(await ownerCall(env, { op: "isOwner", code: String(body.token || "") })).ok) return json({ error: "sign in again", code: "login" }, 403);
  if (!canTalk(env)) return json({ error: "messages are not set up yet" }, 503);
  const text = block(body.text, 1800);
  if (!text) return json({ error: "the message is empty" }, 400);
  if (body.all === true) {
    await inboxCall(env, { op: "say", thread: "0", text });
    return json({ ok: true });
  }
  const target = normalizeId(body.target);
  if (!/^PJ[0-9A-Z]{16}$/.test(target)) return json({ error: "invalid launcher ID" }, 400);
  const shown = "PJ-" + target.slice(2).match(/.{4}/g).join("-");
  const res = await discordJson(env.DISCORD_REPORTS_WEBHOOK, { thread_name: "\u2709\ufe0f " + shown, content: text, allowed_mentions: { parse: [] } });
  if (!res.ok) return json({ error: "discord " + res.status }, 502);
  const thread = snowflake((await res.json()).channel_id);
  if (!thread) return json({ error: "discord gave no post" }, 502);
  const hash = await idHash(target);
  await inboxCall(env, { op: "add", thread, hash });
  await inboxCall(env, { op: "say", hash, thread, text });
  return json({ ok: true });
}

async function reaisPerDollar() {
  for (const [url, pick] of [
    ["https://open.er-api.com/v6/latest/USD", (d) => d.rates.BRL],
    ["https://api.frankfurter.dev/v1/latest?base=USD&symbols=BRL", (d) => d.rates.BRL],
  ]) {
    try {
      const rate = Number(pick(await (await fetch(url)).json()));
      if (rate > 0) return rate;
    } catch (e) {
      console.error("rate: " + e);
    }
  }
  throw new Error("the dollar's rate could not be read, try again");
}

/** Gives a launcher the donor's window, as `tools/donors.py grant` does. */
async function grantDonation(request, env) {
  if (!env.DONORS_TOKEN) return json({ error: "donations are not set up yet" }, 503);
  const body = await developer(request, env);
  if (!body) return json({ error: "not found" }, 404);
  if (!(await ownerCall(env, { op: "isOwner", code: String(body.token || "") })).ok) return json({ error: "sign in again", code: "login" }, 403);
  const target = normalizeId(body.target);
  if (!/^PJ[0-9A-Z]{16}$/.test(target)) return json({ error: "invalid launcher ID" }, 400);
  const value = Math.round(Number(body.value) * 100) / 100;
  if (!(value > 0 && value <= 100000)) return json({ error: "invalid amount" }, 400);
  const reais = body.currency !== "USD";
  const rate = await reaisPerDollar();
  const cents = (n) => Math.round(n * 100) / 100;
  const now = Date.now();
  const grant = {
    id: `g-${iso(now).slice(0, 10).replace(/-/g, "")}-${crypto.randomUUID().slice(0, 6)}`,
    hash: await sha256hex(target),
    amountUsd: reais ? cents(value / rate) : value,
    amountBrl: reais ? value : cents(value * rate),
    amount: reais ? "R$ " + value.toFixed(2).replace(".", ",") : "US$ " + value.toFixed(2),
    granted: iso(now),
    claimed: null,
  };
  await update(
    github(env),
    "grants.json",
    () => ({ grants: [] }),
    (data) => {
      data.grants = [...(data.grants || []), grant];
      return undefined;
    },
    `Grant a donation card (${grant.id})`,
  );
  return json({ grant: { id: grant.id, amount: grant.amount, amountUsd: grant.amountUsd, amountBrl: grant.amountBrl } });
}
