# 11. AI playbook

Instructions for an AI assistant (Claude, ChatGPT, Gemini, a coding agent...) asked to **make a Pojarush mod, port a mod, or
say what is missing**. Follow it in order. Everything it refers to is in this repository.

## Rules that never bend

1. **Do not invent.** No made-up functions, capabilities, files, levels, values or compatibility. If a function is not in the
   [Pojarush API reference](07-pojarush-api-reference.md), Horizon's manual or the source, it does not exist. Say so and offer the closest real option.
2. **Do not claim what you did not run.** Say "built", "checked" or "tested in the sandbox" only after running
   `cargo horizon-mod build`, `check` and `test` and reading the output. Say plainly that nothing was tested on a device when
   that is the case.
3. **Never use Mojang's assets** (textures, sounds, models) or another author's files without a license that allows it.
4. **Respect licenses.** For ports, read the original's license first ([page 8](08-porting.md)). For the maintainer's own
   mods use `Mod Test3 License V1.0` (https://github.com/WandersTest3/Mod-Test3-License-V1.0). Never invent or swap a license.
5. **If the user names a reference file, repository or mod that you cannot read, ask for it** before going on. Never invent its
   content.
6. **No fake features.** Settings, buttons and options must do something real. Do not add placeholder menus.
7. **Report limits honestly.** If part of the request is impossible, say which part and why in one or two lines, then deliver
   the best feasible version.

## Decision flow

```
Request
 ├─ "Make a mod that ..."          -> A. New mod
 ├─ "Port <Java mod / .hmod> ..."  -> B. Port
 ├─ "Can Pojarush do X?" / "what is missing" -> C. Feasibility report
 └─ "Fix / update my mod"          -> D. Change an existing mod
```

### A. New mod

1. **Classify** with [page 1](01-start-here.md): content, Horizon's API (0.2) or Pojarush's API (0.1). Never mix them: each has its own
   crate (`mod_api` or `horizon_mod_sdk`), its own manifest keys and its own functions.
2. **Check feasibility** against [page 7](07-pojarush-api-reference.md) for 0.1, or Horizon's manual and the source of `horizon/crates/horizon-mod-api*` for 0.2. List the functions you will use and their levels. For 0.1, note the highest
   level: it is the mod's minimum game version.
3. **Start from the nearest example** in [`examples`](examples):
   - HUD, setting and key with Horizon's API -> `horizon-coords`
   - command or chat logic -> `hello-command`
   - HUD, settings page, saved settings -> `hud-session-timer`
   - own key -> `key-toggle`
   - a machine or a server mod with Pojarush's API -> `workshop`
   - blocks and items -> `content-glowing-block`
   For larger patterns (inventory, zoom, models, world shapes) open the mod named on the [docs index](README.md#larger-mods).
4. **Create the project** as [page 2](02-setup-and-workflow.md) says for that API.
5. **Write the manifest** with the keys of that API only ([page 3](03-manifest.md)). An unknown key keeps the mod from loading.
6. **Write the code** with the patterns of [page 4](04-horizon-api-mods.md) or [page 5](05-pojarush-api-mods.md). Conventions that match the other Pojarush mods:
   - settings on the mod's own page, with defaults that can be restored;
   - keys the player can change;
   - texts in English, Brazilian Portuguese and European Portuguese;
   - no comments in the code unless the user asks for them (the maintainer's rule), no dead code, simple functions;
   - draw only when something changed; do almost nothing in `frame`.
7. **Verify**:
   ```sh
   cargo horizon-mod build                                   # --wasm for Horizon's API
   cargo horizon-mod check target/horizon-mod/<id>.hmod     # note "needs mod API level N"
   cargo horizon-mod test                                    # 0.1 only: add tests/*.toml
   ```
   Fix every error and warning you can. If `check` prints a trial-run failure, the mod will not load.
8. **Deliver** the `.hmod`, plus the source folder when the user wants it, and a short note (below).

### B. Port

Follow [page 8](08-porting.md): license, classification, concept mapping, one feature at a time. Deliver the feasibility verdict per
feature with the port: ported / partly ported / not possible (and why).

For a mod made for Horizon, install or compile it as it is before thinking of rewriting it.

### C. Feasibility report

Use this exact shape so the maintainer can act on it:

```
Idea: <one sentence>
Verdict: possible | partly possible | not possible today

What works today
- <feature> -> <function(s) and level> (evidence: <page / reference>)

What does not
- <feature> -> missing: <exact function or event>, because <reason>
  Proposed addition: <name>(<args>) -> <return>, capability <x>, level +1

Not verified
- <anything you could not check>

Closest alternative: <what could be built now>
```

Base every line on [page 10](10-limits.md), the references or the source. If you are unsure, move it to "Not verified".

### D. Change an existing mod

1. Read the existing source and manifest before editing. Keep the architecture, names and file layout.
2. **Raise the version** (last digit first: `1.0.0` -> `1.0.1`; the site refuses a version already published).
3. Keep saved settings readable: if a key is renamed or its unit changes, convert the old value on load (see Auto Totem's `delay`
   -> `delay_ms`).
4. Re-run `build`, `check`, `test`.

## What to hand back

Keep it short and verifiable:

```
Built: <id> <version> (<kind>) - <file name>
Needs: mod API level <N>, Pojarush <version>, <64-bit only | any device>
Checked: cargo horizon-mod check passed; test passed (<n> steps)
Not tested on a device: <keys / screens / drawing / ...>
Limits: <what the mod does not do>
```

Include the changelog line for the site and the files that must be installed.

## Common mistakes seen in practice

| Mistake | Fix |
|---|---|
| Calling a function from a newer level than the player's game | check the level column; avoid it or document the minimum |
| Forgetting `experimental = [...]` | repeat every experimental capability |
| Redrawing every frame | remember the last output and skip identical calls |
| Using ticks for millisecond delays | use `frame(seconds)` and accumulate milliseconds |
| Treating `ui_select` row as a value for a button | a button click is row 0; a slider's row is its position |
| Using `minecraft`, `icon` or `[contact]` with `api = "0.2"` | they belong to Pojarush's API; see page 3 |
| Building a Horizon API mod without `--wasm` | phones can't run source code |
| Using the SDK of Horizon's current nightly | build inside this repository, against the game Pojarush has |
| Assuming the test sandbox simulates keys or drawing | it does not; say what needs a device |
| Putting Mojang's textures in the `.hmod` | reference vanilla textures by id instead |
| Declaring compatibility that was not verified | write only what you checked |
| Renaming `id` between versions | the id is the identity on the site and for saved settings |

## Where to look things up

| Need | File |
|---|---|
| A function of Pojarush's API and its level | [07-pojarush-api-reference.md](07-pojarush-api-reference.md) |
| A record or enum field of Pojarush's API | [`horizon/docs/api/mods-reference.md`](../../horizon/docs/api/mods-reference.md) |
| Horizon's API | [`horizon/docs/modding/src/`](../../horizon/docs/modding/src/SUMMARY.md) and `horizon/crates/horizon-mod-api*` |
| A working example | [`examples/`](examples) and [`horizon/mods/`](../../horizon/mods) |
| Data formats of content mods | [Horizon's content mods page](../../horizon/docs/modding/src/how-to/content-mods.md) |
| What the site accepts | [09-publishing.md](09-publishing.md) and [`site/public/config.json`](../../site/public/config.json) |
