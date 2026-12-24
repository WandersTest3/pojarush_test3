# Pojarush mod toolchain

Everything needed to build code mods with Pojarush's own API (`.hmod`, Rust compiled to WebAssembly).

| Piece | What it is |
|---|---|
| `horizon-mod-sdk` | The Rust library a mod uses to talk to the game (`horizon/crates/horizon-mod-sdk`) |
| `cargo-horizon-mod` | The tool that creates, builds, tests and checks a mod (`horizon/crates/cargo-horizon-mod`) |
| `template/` | A ready mod project with a GitHub workflow that builds the `.hmod` for you |
| `install.sh` | Installs the tool on a computer |

## Without a computer: build on GitHub

1. Make your own repository from the contents of `template/` (copy the folder, including `.github`).
2. Edit `horizon-mod.toml` (`id`, `name`, `description`, `authors`) and `src/lib.rs`, and the `name` in `Cargo.toml`
   to match the `id`.
3. Commit. The **Build mod** workflow runs in the Actions tab: it builds, tests and checks the mod, and keeps the
   `.hmod` as the `mod` artifact.
4. Publish a release and the workflow attaches the `.hmod` to it.
5. Put the `.hmod` in Pojarush's mods folder, or add it from the Mods screen.

The first run installs the tool and takes several minutes; later runs reuse it.

## On a computer

```sh
sh toolchain/install.sh
cargo horizon-mod new my-mod --template code
cd my-mod
cargo horizon-mod build
cargo horizon-mod test
cargo horizon-mod check target/horizon-mod/my_mod.hmod
```

In the new project's `Cargo.toml`, `horizon-mod-sdk` can stay a path to a clone of this repository, or be the git
dependency the template uses:

```toml
horizon-mod-sdk = { git = "https://github.com/WandersTest3/Pojarush_Test3" }
```

## Rules for published mods

- `id` is lowercase letters, digits and `_`; `version` goes up with every release.
- List only the capabilities the mod uses; players see them before turning it on.
- `render`, `input`, `ui` and `recipes` also go in `experimental = [...]`.
- Set `minecraft = "26.3"` (or the versions the mod was made for).
- Mods that are part of Pojarush's mod collection use the Mod Test3 License V1.0:
  https://github.com/WandersTest3/Mod-Test3-License-V1.0

The full guide, with the API and examples, is in [`docs/mods/`](../docs/mods/README.md).
Code mods run on 64-bit phones only.
