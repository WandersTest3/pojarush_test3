# 9. Publishing on the Pojarush Mods site

The site is https://wanderstest3.github.io/Pojarush_Test3/. The launcher's Packs page shows its mods, and players download from
both. How the site works inside is in [`site/README.md`](../../site/README.md).

## Before sending

- `cargo horizon-mod check <file.hmod>` passes and the file has at most 5 MiB.
- A code mod with Horizon's API is built with `--wasm`. A file with only source code is refused, because phones can't run it.
- `version` is higher than the last one published, and `id` is the same as always.
- You may publish it: it is yours, or its license allows it and the authors are credited. No file from Mojang.
- The description says what the mod does, and what it doesn't when that isn't obvious.

## Sending

1. Open **Upload** on the site and sign in with GitHub. The first time, the site makes a small public repository in your account,
   `pojarush-uploads`, where your files wait for the bot.
2. Choose the `.hmod`. The site reads its name, version, license and icon.
3. Fill in the short description, up to 3 categories, the license, the first Pojarush version it works on and, if you like, a
   gallery of up to 5 images. The starred one is the banner.
4. Tap **Publish**. The page shows each step: preparing, sending, checking and updating the site. It usually takes about a
   minute. You can leave: a notice follows you around the site and says when it is live or why it was refused.

| | Limit |
|---|---|
| `.hmod` | 5 MiB |
| Icon | 2 MiB, at least 8×8 px |
| Images | 8 MiB each, up to 5 |
| Short description | 160 characters |
| Description | 20,000 characters |

## Updating and deleting

- **New version:** send the new file from the same page. Only the mod's owner can, and a published version can't be sent again.
- **Change the page:** the pencil on the mod's page edits the texts, images, categories and license.
- **Delete:** at the end of the edit page, one version or the whole mod. It leaves your screen at once and the site in about a
  minute. It can't be undone.

## What the bot checks

- The file is a valid mod for the game, read with the game's own code, and its `id` and `version` are well formed.
- You own the `id`, or nobody does. The first person to publish an `id` owns it.
- Images are really PNG, JPEG or WEBP.

It doesn't run the mod and doesn't judge what it does.

## HUDs

A HUD is a control layout: a `.json` of up to 1 MiB, an optional `.zip` of up to 5 MiB with its icons, and 1 to 5 pictures.
Choose the launchers it works on. To update one, send its files again with a new picture.
