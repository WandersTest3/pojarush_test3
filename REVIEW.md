# Code review — Peak (branch `arena/cad3bce2-peak`)

Review of the repository: a Minecraft: Java Edition launcher for Android that runs the
Rust **Horizon** engine. Scope covered: launcher Kotlin (`MainActivity`, `Backend`, `Accounts`,
`Migrations`, `GameDefaults`, `LauncherId`, `OpeningCover`), the engine config under
`assets/game-defaults/`, the Gradle build, and docs. The existing tests (`DonorsTest`,
`JavaRuntimeTest`, `ControlExportTest`, `ControlLayoutTest`, `LayoutZipTest`, `PojavLayoutTest`,
`ModPackageTest`) were checked for coverage.

> Authorship note: per `AGENTS.md`/`LICENSE`, the original author is **Wanders_Test3**. Nothing
> in this branch removes or alters that credit, the license, or the donation/about strings. The
> *display name* is branded; the author and license stay.

## Status of this branch

| Deliverable | State |
|---|---|
| Review (this file) | Done |
| 6 Sodium-style presets + loader + docs | Done (`assets/performance-presets.json`, `PerformancePresets.kt`, `docs/optimization-presets.md`) |
| Graphics-page preset picker | Done (`PerformancePresetSettings` in `SettingsUi.kt`, wired into the Graphics section) |
| Mock launcher UI images | Done (`mock-ui-launcher-home.png`, `mock-ui-intro-animation.png`, `mock-ui-graphics-presets.png`) |
| Intro animation on app entry | Done (`ui/IntroOverlay.kt`, shown once per launch, tap to skip) |
| Rename repo → `Peak`, display/APK/branding | Done (see §5) |
| Unit tests for presets + migrations | Done (`PerformancePresetsTest`, `MigrationsTest`) |
| Run the test suite | **Not run here** — no JVM in this sandbox. Run `./gradlew :Pojarush:testDebugUnitTest` locally/CI |

## 1. Bugs and risky code

1. **`Backend.kt` — donor/backend URL pointed at the upstream author's repo.**
   `DATA` now points at this repository's `donors` branch
   (`https://raw.githubusercontent.com/kushaladhikari982648-lgtm/Peak/donors/`), and the
   backend worker's `DATA_REPO` default matches. **Follow-up:** the `donors` branch
   (`config.json`, `donors.json`, `grants.json`, `skins/`) must exist on *this* repo — run the
   one-time setup in `backend/README.md` (deploy workflow + secrets). Until then
   `refreshConfig()` fails soft: no supporter cards, no report API address, no crashes.
   Also consider deriving `DATA` from `BuildConfig`/`gradle.properties` so it tracks renames,
   and adding a host allowlist to `valid()` (defense in depth against a tampered `config.json`).

2. **`MainActivity.kt` — `PlayButton.launch()` hardcodes `delay(2500)` before `launching = false`.**
   The Play button stays disabled for a fixed 2.5 s regardless of what the game actually did.
   **Fix:** drive `launching` from `HorizonManager.state` / the `OpeningCover` lifecycle instead
   of a magic constant.

3. **`MainActivity.kt` — two divergent "start the game" paths.** `playIfAsked()` (intent-driven)
   and `PlayButton.launch()` (button) recompute `isSupported()` / `isPrepared()` separately and
   handle the opening cover differently. They can drift. **Fix:** extract one `fun startGame()`
   used by both.

4. **`MainActivity.kt` `OnboardingFlow` — onboarding can finish without downloading the game.**
   At step 2 the user can tap *Continue* before starting the download, advancing to the
   wallpaper step and ending onboarding with the game never prepared.
   **Fix:** gate step 3 on `downloadStarted`, not just `continued`.

5. **`MainActivity.kt` `onResume` — `Donors.refresh` fires a network call on *every* resume.**
   No debounce/coalescing. **Fix:** only refresh if the cached donor data is older than N minutes.

6. **`Migrations.kt` `leftovers()` — path assumptions verified, now tested.** It deletes
   `Paths.publicRoot/logs` and `Paths.publicRoot/crash-reports`, while the live logs are at
   `publicRoot/horizon/game/logs` (`HorizonManager.logsDir`) and crash reports at
   `…/game/crash-reports` — distinct paths, so the deletion is safe. `MigrationsTest` now pins
   the `merge()` behaviour (moves without overwriting, removes the source, ignores plain files).

7. **`GameDefaults.write()` — default values win over the player's for the same key.** It keeps
   the player's lines whose keys are *not* in the defaults, then appends the defaults, so for
   any shared key the default is the last line and wins. Harmless on first launch (player has
   not changed anything) but a smell if `assets/game-defaults` is edited.
   **Fix:** skip keys the player already set, or document the "first apply only" guarantee.

8. **`Backend.kt` `fetchBytes()` — loads the whole body before checking size.** `.bytes()` reads
   up to ~1 MB into memory, then discards it if too large. **Fix:** check `Content-Length` first
   or cap the stream while reading.

9. **Asset/release URLs intentionally still point at the upstream author's repo** (kept so the
   app keeps working — they are hosts, not branding):
   - `JavaRuntime.SOURCE` (pinned JRE download), `ModRegistry.COMPILED` (compiled-mod releases),
     `Wallpaper` release assets, `ModRegistry.POJARUSH_SITE` (live mods catalog),
     `UpdateUi.RELEASES` (update feed).
   - **Decision needed:** when this fork publishes its own releases, point `UpdateUi.RELEASES`
     at this repo, or users will be offered upstream builds. `JavaRuntime`/`ModRegistry`/
     `Wallpaper` can stay upstream (pinned assets) or be mirrored.

## 2. Missing tests

Backfilled in this branch:

- **`PerformancePresetsTest`** — parsing (including malformed entries), key-merge semantics
  (replace/append/idempotent/duplicate-key), empty overrides no-op.
- **`MigrationsTest`** — `merge()` move/copy/no-overwrite/no-op behaviour, and
  `renameStorageFolder()` (the `/Pojarush_Test3` → `/Peak` data-preserving rename).

Still missing (highest value first):

- `Backend` (config parsing, the `valid()` guard, `fetchBytes` size cap).
- `Accounts` / `ElyAuth` / `MicrosoftAuth` (token refresh/serialize paths).
- `GameDefaults` (the key-merge/override behaviour in `write()` and `folder()`).
- No instrumentation / UI tests.

## 3. Documentation gaps

- **Closed in this branch:** `README.md` release/folder links now point at the renamed repo;
  `docs/optimization-presets.md` documents the presets *and* the shipped picker;
  `docs/building.md` already documents `OAUTH_CLIENT_ID` (line 14) and the preparation bundle
  (`tools/prepare_bundle.py`, line 22) — no gap there after all.
- **Open:** document in `building.md` how to bump `horizon/ENGINE` and `pojarush_sdk_commit`
  (one paragraph).
- **Open:** `backend/README.md` should say the one-time setup must run against *this* repo
  after the rename (the raw URL in it was updated; the branch must still be created).

## 4. Developer-experience fixes

- **`.gitignore` now ignores `.oauth_client_id.txt`** (was committable; fixed in this branch).
  Signing secrets were already ignored.
- `Backend.valid(url)` only checks `https://` and length < 200. Add a host allowlist so a
  compromised donor `config.json` cannot redirect the API to an attacker host.
- Pin/document how to bump `horizon/ENGINE` and `pojarush_sdk_commit`.
- Consider a Gradle/`tools` script to scaffold the preparation bundle so new contributors do
  not hit the "incomplete bundle" Gradle error blind.

## 5. The rename (repo + APK + display name)

Display name is **Peak** (no dash). The package id, module folder, and internal identifiers
stay, so installed updates keep working and CI paths remain valid. Author **Wanders_Test3** and
the LICENSE are untouched.

Changed:

- **GitHub repo:** `kushaladhikari982648-lgtm/Peak-` → `kushaladhikari982648-lgtm/Peak`
  (old URLs redirect).
- **Display name:** `app_name` → `Peak` in all 20 locale `strings.xml`; launcher header chip;
  `exit_title`, storage/onboarding/keep-alive strings; in-app prose.
- **APK file names:** `Peak-arm64-v8a-release.apk` etc. (output rename in
  `Pojarush/build.gradle.kts`); README table, `docs/building.md`, and the emulator/phone
  workflow paths updated to match.
- **Gradle:** `rootProject.name = "Peak"`; `applicationId = "com.wanderstest3.peak"`
  (namespace `com.wanderstest3.pojarush` kept).
- **Storage folder:** `Paths.FOLDER = "Peak"`; `renameStorageFolder()` moves an existing
  `/Pojarush_Test3` to `/Peak` once, the first time storage access is available, so worlds,
  packs, layouts and logs survive.
- **Backend:** `Backend.DATA`, worker `DATA_REPO`, Discord embed label, `backend/README.md`.
- **Docs/branding:** `README.md`, `docs/building.md`, `docs/making-mods.md`,
  `docs/making-shaders.md`, `toolchain/*` clone URLs → this repo (the live
  `Pojarush_Test3-Mods` catalog site link is kept — it still exists).
- **Network identity:** `Backend` and `Modrinth` User-Agent strings.
- **Export target label:** layouts exported for this launcher are labelled `Peak`
  (`LayoutLauncher.PEAK`); the JSON format is unchanged.

Deliberately unchanged: package/namespace `com.wanderstest3.pojarush`, module folder
`Pojarush/`, `POJARUSH_*` env vars, the bundled HUD folder `Pojarush_Test3_UI_V1.0`
(on-disk identifier; renaming it would re-install bundled images for nothing), `horizon/` crate
names and mod ids, signing-certificate DN in `SIGNING.md` (factual), gradle property names
`pojarush_version_*`, and the asset-host URLs listed in §1.9.

## 6. Suggested order (remaining)

1. Run `./gradlew :Pojarush:testDebugUnitTest` (and a release build) outside this sandbox.
2. Create the `donors` branch on this repo (`backend/README.md` setup) so reports/donor cards
   work against the new `Backend.DATA`.
3. Fix #2–#5 (launch-path cleanups) and #7 (`GameDefaults` merge order).
4. Decide #9 (update feed + asset hosts) when the first fork release is published.
5. Backfill the remaining unit tests in §2.
