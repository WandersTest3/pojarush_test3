# Pojarush_Test3

**Minecraft: Java Edition 26.3 on Android, running natively.**

Pojarush is a launcher for phones and tablets that plays Minecraft through
[Horizon](https://github.com/horizon-rust/horizon), a rewrite of Minecraft: Java Edition in Rust. The game runs
directly on the phone, without Java while you play.

> Pojarush is not an official Minecraft product and is not affiliated with Mojang or Microsoft. No Mojang file ships
> with the app: the launcher downloads the game from Mojang. You need to own Minecraft: Java Edition.

## Download

Get the latest version on the [Releases](https://github.com/WandersTest3/Pojarush_Test3/releases) page and install
the APK for your device:

| APK | For | Code mods |
|---|---|---|
| `Pojarush-arm64-v8a` | 64-bit phones (almost every recent phone) | Yes |
| `Pojarush-armeabi-v7a` | Older 32-bit phones | No (content mods only) |

Both APKs update each other, so you can switch at any time.

## Getting started

1. Open the launcher and add an account: **Microsoft**, **Ely.by** or **Offline** (a player name).
2. Optional: allow access to the storage, so your worlds, packs and settings stay in a `Pojarush_Test3` folder you can
   reach.
3. Tap **Play**. The first time, the launcher downloads Minecraft 26.3 from Mojang (about 700 MB with sounds) and
   prepares it for a few minutes.

## What you get

- **Touch controls:** ready-made Pojarush and Bedrock layouts for phones and tablets, a full editor, an icon pack,
  import of layouts from ZalithLauncher2, Fold Craft Launcher, PojavLauncher and DroidBridge, and export to each of
  them (and to Cryogenic Launcher, ZalithLauncher, Pojav Glow·Worm, Amethyst and MojoLauncher). Layouts carry a name,
  version, author and description.
- **Mods, resource packs and shaders:** OptiFine/Iris shader packs, Java Edition resource packs and `.hmod` mods,
  installed from the **Packs** page (Pojarush Mods, Horizon's catalog and Modrinth) or from a file.
- **Accounts and skins:** Microsoft, Ely.by and offline accounts, with a skin preview.
- **Make it yours:** wallpapers (including videos), launcher color, fonts, menu music, mouse cursor and floating menu
  icon.
- **A guided tour** the first time, while Minecraft downloads; see it again in **Other**, where a tap anywhere goes on.
- **19 languages**, chosen in **Other → Interface → Language**.
- **Report a problem** from the Play page: describe it, add up to 5 photos and a video, and your logs go with it. Up to 2 reports a day.
  If the team needs something else from you, its message opens in the launcher and you can answer it there.
- **Voice chat** for servers with Simple Voice Chat, as a mod of its own: install **Voice Chat** and turn it on.
- **Supporters** who donate appear on everyone's loading screen for a month, with their skin, name and a message.

## Where your files are

With storage access, everything is in `Pojarush_Test3/` at the root of the phone's storage:

| Folder | What it holds |
|---|---|
| `horizon/game/saves/` | Worlds |
| `horizon/game/resourcepacks/` | Resource packs |
| `horizon/game/shaderpacks/` | Shader packs |
| `horizon/game/mods/` | Mods (`.hmod`) |
| `horizon/game/config/` | The mods' own settings |
| `horizon/game/screenshots/` | Screenshots |
| `horizon/game/logs/` | Game logs (`latest.log`), useful when reporting a problem |
| `controls/` | Control layouts (`.json`) |

Button icons live in `Android/data/com.wanderstest3.pojarush/files/hud_image/`, out of the gallery.

## Mods

Find mods for Pojarush on the [Pojarush Mods](https://wanderstest3.github.io/Pojarush_Test3-Mods/) site, or straight
from the **Packs** page of the launcher, which also opens Horizon's own catalog:

- Content and WebAssembly mods install and run as they are.
- Native mods (`.hnmod`, or `.hmod` with Rust source inside) are made to be compiled together with the game on a
  computer. Pojarush installs the version compiled for it to WebAssembly by the **Compile mods** workflow; the ones
  that change the game's own code can't be compiled that way yet, and the catalog says so. One that isn't there yet can
  be compiled on a 64-bit phone, from the button on its row.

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
- The Java area takes the idea of its downloads, its manager and its settings for each version from
  [Fold Craft Launcher](https://github.com/FCL-Team/FoldCraftLauncher), and that of a picture for each version from
  [Cryogenic Launcher](https://github.com/RussoViller/Cryogenic-Launcher); it has none of their code. What Minecraft Java
  runs on (OpenJDK, MobileGlues, GL4ES, Krypton Wrapper, LTW, Mesa, LWJGL, GLFW, SDL, OpenAL Soft and others) is listed with
  its authors and licenses in the branch [`java`](https://github.com/WandersTest3/Pojarush_Test3/tree/java).
