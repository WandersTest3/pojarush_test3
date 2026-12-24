# 2. Setup and workflow

Three ways to build a mod. All give the same `.hmod`.

| Way | Needs | Good for |
|---|---|---|
| [GitHub builds it](#without-a-computer-github-builds-it) | A GitHub account | Pojarush API mods, from a phone |
| [The phone compiles it](#on-the-phone-the-launcher-compiles-it) | 64-bit phone, 350 MB of download, 3 GB free | Horizon API mods, from a phone |
| [A computer](#on-a-computer) | Rust | Everything |

## Without a computer: GitHub builds it

For mods with Pojarush's API.

1. Make a repository with the contents of [`toolchain/template/`](../../toolchain/template), its `.github` folder included.
2. Change `id`, `name`, `description` and `authors` in `horizon-mod.toml`, `name` in `Cargo.toml` to match the `id`, and
   write the mod in `src/lib.rs`.
3. Commit. In the **Actions** tab, **Build mod** builds, tests and checks it, and keeps the `.hmod` as an artifact.
4. Publish a release and the workflow attaches the `.hmod` to it.

The first run compiles the tool and takes several minutes. The next ones reuse it.

## On the phone: the launcher compiles it

The launcher has a Rust compiler of its own for mods with **Horizon's API** that come as source code. It is what the
**Compile** button of the Packs page uses for native mods, and it works for a mod of yours too.

1. Lay the project out as on [page 4](04-horizon-api-mods.md), with this dependency:

   ```toml
   [dependencies]
   horizon-mod-api = { path = ".horizon/sdk/api/crates/horizon-mod-api" }
   ```

2. Add an empty `[native]` table at the end of `horizon-mod.toml`. It tells the launcher that the file is source code; the
   launcher takes it out before compiling.
3. Zip the project with `horizon-mod.toml` at the root of the zip, not inside a folder, and name it `my_mod.hmod`.
4. Import it on the **Packs** page and tap **Compile**. The first time, the compiler is downloaded.
5. If it fails, **Copy log** gives the compiler's messages.

The launcher refuses a project with `build.rs`, `[patch]`, a procedural macro of its own, dependencies from git, or
`[[native.*]]` rows and `internals`, which change the game's own functions. Dependencies from crates.io are fine.

These steps come from the launcher's code (`ModCompiler.kt`); making a mod from nothing this way was not tried on a phone
for this guide.

## On a computer

```sh
git clone --depth 1 https://github.com/WandersTest3/Pojarush_Test3
rustup target add wasm32-unknown-unknown
cargo install --path Pojarush_Test3/horizon/crates/cargo-horizon-mod
```

You need [Rust](https://rustup.rs). [`toolchain/install.sh`](../../toolchain/install.sh) installs the same tool without a clone, but
it downloads the whole repository to do it.

One tool serves both APIs. It looks at `api` in the manifest: `"0.1"` and `"0.3"` go to Pojarush's part, `"0.2"` to Horizon's.

| Command | Pojarush's API (0.1, 0.3) | Horizon's API and content (0.2) |
|---|---|---|
| `new <path> --template ...` | `code` | `content`, `native` or `wasm` |
| `build` | Builds the `.hmod` | Content mods |
| `build --wasm` | Not used | Code mods |
| `test` | Runs `tests/*.toml` without the game | Not used: write Rust tests |
| `check <file.hmod>` | Manifest, API level, permissions and a trial run | Manifest and package |

The result is in `target/horizon-mod/<id>.hmod`, or in `$CARGO_TARGET_DIR/horizon-mod/` when that variable is set.

### A Pojarush API project

```sh
cargo horizon-mod new my-mod --template code --sdk-path Pojarush_Test3/horizon/crates/horizon-mod-sdk
cd my-mod
cargo horizon-mod build
cargo horizon-mod test
cargo horizon-mod check target/horizon-mod/my_mod.hmod
```

Without `--sdk-path` the project takes the SDK from this repository by git, which makes the first build download all of it.

### A Horizon API project

Keep it inside the clone, in `horizon/mods/`. Then it is compiled against the exact game Pojarush has:

```sh
cp -r Pojarush_Test3/docs/mods/examples/horizon-coords Pojarush_Test3/horizon/mods/my-mod
cd Pojarush_Test3/horizon/mods/my-mod
rustup component add rust-src
cargo horizon-mod build --wasm
```

`cargo horizon-mod new <path> --template wasm` also works, but it takes the SDK of Horizon's current nightly, which may be
newer than Pojarush's game. The game refuses a mod that uses a call it doesn't have.

## Test scripts (Pojarush's API)

`cargo horizon-mod test` plays the steps of `tests/*.toml` against the mod, without the game:

```toml
[[step]]
expect.commands = ["timer"]

[[step]]
ticks = 100
command = "timer"
expect.feedback = "Session time 00:00:05"
```

A step can have `reload`, `title-screen`, `player`, `clock`, `ticks`, `frames`, `chat` and `command`. `expect` can have
`commands`, `chat`, `feedback`, `error`, `panel`, `corner` and `stopped`. Keys, the inventory, screens and drawing are not
simulated: they need the game.

## Installing on the phone

1. Import the `.hmod` on the launcher's **Packs** page, or copy it to `Pojarush_Test3/horizon/game/mods/`.
2. Start the game again.
3. If something is wrong, read `Pojarush_Test3/horizon/game/logs/latest.log`. A Pojarush API mod's lines read
   `[mod <id>] message`.

The first start with a new code mod takes longer: the game compiles it and keeps the result.

## Versions

Raise `version` on every release. A version published on the site can't be sent again.
