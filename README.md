# Peak

**Minecraft: Java Edition 26.3 on Android, running natively.**

Peak is a launcher for phones and tablets that plays Minecraft through
[Horizon](https://github.com/horizon-rust/horizon), a rewrite of Minecraft: Java Edition in Rust. The game runs
directly on the phone, without Java while you play.

> Peak is not an official Minecraft product and is not affiliated with Mojang or Microsoft. No Mojang file ships
> with the app: the launcher downloads the game from Mojang. You need to own Minecraft: Java Edition.

## Download

Get the latest version on the [Releases](https://github.com/kushaladhikari982648-lgtm/Peak/releases) page and install
the APK for your device:

| APK | For | Code mods |
|---|---|---|
| `Peak-arm64-v8a` | 64-bit phones (almost every recent phone) | Yes |
| `Peak-armeabi-v7a` | Older 32-bit phones | No (content mods only) |

Updates require the same Android package ID and signing certificate, a compatible device ABI,
and a non-decreasing internal version code. Earlier prereleases may not update in place;
see the signing plan below before uninstalling or clearing any data.

## Current release issue and next steps

**Status: [Peak 1.0.1 Prerelease](https://github.com/kushaladhikari982648-lgtm/Peak/releases/tag/v1.0.1)
has been reissued with two CI-tested APKs signed by the permanent Peak key. The build
is [run 52784637351](https://github.com/kushaladhikari982648-lgtm/Peak/actions/runs/52784637351)
from commit `b8b9ecd89e11b30b5405a66bff3a606482eb278c`; the existing `v1.0.1`
tag still points to its original source commit. Phone installation and Minecraft
preparation remain unverified.**

Earlier builds could generate a temporary signing key on every CI run. APKs signed with
different keys cannot update each other, even when the name and package ID are identical.
The workflow now refuses to publish with a temporary key, checks the keystore (store, alias,
key password and pinned public certificate) before building, verifies both APKs' signatures
and shared certificate, and checks that the internal version code never goes backwards from
a published tag.

The launcher's download handling was also hardened for unstable phone connections: cancelled
prepares stop their in-flight transfers so a retry cannot write the same partial file
concurrently, partial files are reset when trying another accepted Mojang version manifest,
and resumable transfers reject compressed or invalid resume responses. These fixes are
included in the signed reissue, but still need a real-device test.

### Release checklist and remaining phone checks

1. **Keep using the EXISTING backed-up signing identity.** The owner configured the
   Peak-named Actions secrets and the CI signing check has validated the store, alias,
   key password and pinned certificate. The current Arena GitHub connection still
   receives HTTP 403 when *listing* Actions secrets; CI verifies them without reading
   their values back. Do **not** run the key-generation helper or rotate this identity.
2. **Safeguard the identity.** The owner approved a fresh start because only their test
   installation is affected. The new key and password are in an owner-only private backup;
   keep an additional offline copy. Never put either in a public commit, release asset,
   issue or chat. The public certificate digest is pinned in the repo for future releases.
3. **Signed reissue complete.** Both reissued 1.0.1 APKs passed CI tests, package/version
   checks and certificate verification before replacing the two APK assets of the existing
   `v1.0.1` prerelease. Their internal codes are 1152 (64-bit) and 1151 (32-bit). The tag
   remains at the original source commit; the release description identifies the actual
   tested build commit and run ID. The rolling `nightly` build is *not* the numbered
   prerelease. Future updates should use new version tags and the same signing identity.
4. **Perform one test-install migration if needed.** If the old temporary key is lost, a new
   key cannot update that installation in place. Export any wanted worlds and settings
   before uninstalling. After the one-time reinstall, future updates should work without
   uninstalling, provided signing identity and version-code rules are preserved.
5. **Verify on the phone** that Minecraft preparation/downloads complete. Test whether
   the replacement APK can update the installed app; if Android rejects a different
   signing certificate, back up data before considering a one-time reinstall.

Do not uninstall or clear app data just to troubleshoot the current error. Keep the old
installation until backups and a tested replacement installation are ready. The reissued
APKs passed signed CI checks, but the reported phone/network failure still needs device
verification.

For owner setup instructions and the helper, see [Release signing](docs/release-signing.md).
No GitHub token, keystore or password should be sent in chat.

## Getting started

1. Open the launcher and add an account: **Microsoft**, **Ely.by** or **Offline** (a player name).
2. Optional: allow access to the storage, so your worlds, packs and settings stay in a `Peak` folder you can
   reach.
3. Tap **Play**. The first time, the launcher downloads Minecraft 26.3 from Mojang (about 700 MB with sounds) and
   prepares it for a few minutes.

## What you get

- **Touch controls:** ready-made Peak and Bedrock layouts for phones and tablets, a full editor, an icon pack,
  import of layouts from ZalithLauncher2, Fold Craft Launcher, PojavLauncher and DroidBridge, and export to each of
  them (and to Cryogenic Launcher, ZalithLauncher, Pojav Glow·Worm, Amethyst and MojoLauncher). Layouts carry a name,
  version, author and description.
- **Mods, resource packs and shaders:** OptiFine/Iris shader packs, Java Edition resource packs and `.hmod` mods,
  installed from the **Packs** page (Pojarush Mods, Horizon's catalog and Modrinth) or from a file.
- **Accounts and skins:** Microsoft, Ely.by and offline accounts, with a skin preview.
- **Make it yours:** wallpapers (including videos), launcher color, fonts, menu music, mouse cursor and floating menu
  icon.
- **19 languages**, chosen in **Other → Interface → Language**.
- **Report a problem** from the Play page: describe it, add up to 5 photos and a video, and your logs go with it. Up to 2 reports a day.
- **Supporters** who donate appear on everyone's loading screen for a month, with their skin, name and a message.

## Peak launcher interface

This branch adds a rounded bento dashboard, labeled navigation, spring/jelly press feedback,
and a short, skippable opening logo reveal. Launcher motion uses its own timing, independent
of Android animation-scale settings, and can be disabled with the launcher's Reduce motion
or Opening animation settings. Android system splash/window transitions remain system-controlled. Existing player customization is preserved; new installs
use a lavender/mint palette and the system font.

Choose an image, GIF or video in **Interface → Wallpaper**. Video wallpapers loop and can be
paused from the header; playback also pauses when the launcher is not resumed, including
while playing the game. The built-in landscape is a lightweight static fallback.

The startup guide/tour has been removed. Add accounts from **Accounts**; **Play** still checks
for an account and downloads/prepares the game on first use. Shared storage is optional.

**Packs → Resource packs / Shaders → Download → CurseForge** provides the official API catalog
when an approved application key is configured at build time. Builds without a key offer
**Open site** and **Import** for downloaded ZIPs instead. See [CurseForge setup](docs/curseforge.md).

## Where your files are

With storage access, everything is in `Peak/` at the root of the phone's storage:

| Folder | What it holds |
|---|---|
| `horizon/game/saves/` | Worlds |
| `horizon/game/resourcepacks/` | Resource packs |
| `horizon/game/shaderpacks/` | Shader packs |
| `horizon/game/mods/` | Mods (`.hmod`) |
| `horizon/game/screenshots/` | Screenshots |
| `horizon/game/logs/` | Game logs (`latest.log`), useful when reporting a problem |
| `controls/` | Control layouts (`.json`) |

Button icons live in `Android/data/net.pl.peak/files/hud_image/`, out of the gallery.

## Mods

Find mods for Peak on the [upstream mods catalog](https://wanderstest3.github.io/Pojarush_Test3-Mods/) site, or straight
from the **Packs** page of the launcher, which also opens Horizon's own catalog:

- Content and WebAssembly mods install and run as they are.
- Native mods (`.hnmod`, or `.hmod` with Rust source inside) are made to be compiled together with the game on a
  computer. Peak installs the version compiled for it to WebAssembly by the **Compile mods** workflow; the ones
  that change the game's own code can't be compiled that way yet, and the catalog says so.

Mods that need others bring them along, and the launcher warns before starting a game that would refuse to open.
Fabric, Forge and NeoForge `.jar` mods don't run in Horizon.

## For creators

- [Making mods](docs/making-mods.md)
- [Making shaders](docs/making-shaders.md)
- [Building the launcher](docs/building.md)
- [The backend: problem reports and supporter cards](backend/README.md)

## Credits and license

- Created and maintained by **Wanders_Test3**. See [LICENSE](LICENSE).
- [Horizon](https://github.com/horizon-rust/horizon) (LGPL-3.0-or-later), in `horizon/`, with Pojarush's changes under
  the same license. The app shows its license and notices in **Other**.
- The upscaler a mod can ask the game for is inspired by [NeoGGTU](https://github.com/Lakussik/GGTU); it was written
  from scratch and uses none of NeoGGTU's code.
- The Java runtime used to prepare the game comes from Zalith Launcher 2.

## Peak package identity

The Android application ID and namespace are `net.pl.peak`. Peak installs separately from the
original package and uses a `Peak` shared-storage folder. Existing private app data is not
automatically accessible: back up worlds and packs before uninstalling the old app, then
copy them to the equivalent folders under `Peak` after granting storage access.

Birthday notifications, timed donation prompts, donation buttons and donor-enrollment popups
are removed. About, original-author attribution and third-party licenses remain available.
The original launcher was created by Wanders_Test3; this rebrand does not change its ownership
or license. See [LICENSE](LICENSE) and [compatibility details](docs/peak-rebrand.md).
