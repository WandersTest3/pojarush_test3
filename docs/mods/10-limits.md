# 10. Limits

What a mod can't do in Pojarush 3.0.2, and what depends on the API you choose.

## For every mod

| Limit | Why |
|---|---|
| `.jar` mods don't load (Fabric, Forge, NeoForge, Quilt) | The game has no Java classes |
| No mixins, and no other change to the game's own functions | They are compiled into the game on a computer, and the app ships the game ready |
| Code mods run on 64-bit phones only | The 32-bit game has no WebAssembly |
| Mods load when the game starts | Start it again after a change |
| Up to 5 MiB on the site | `site/public/config.json` |

## By API

| You want | Pojarush's API (0.1, 0.3) | Horizon's API (0.2) |
|---|---|---|
| New mobs with a look and goals of their own | No: a server mod can only drive a vanilla mob | Yes |
| Machines, blocks that keep data | Partly: the mod keeps the data itself | Yes, block entity types |
| Container menus | Chest-shaped menus, in server mods | Yes |
| New dimensions | No | See [dimension shape](../../horizon/docs/modding/src/how-to/world/dimension-shape.md) |
| Client and server halves that exchange data | No binary channel | Yes |
| Requests to a web address | No | No: only native mods can |
| Mouse buttons and key combinations as keys | One key for each binding | See [input](../../horizon/docs/modding/src/how-to/client/input.md) |
| Moving any inventory slot | Only swaps with the off hand | Yes, clicks on the player's menu |
| Keep running after the game updates | Yes, by API level | Often has to be compiled again |

A "yes" means Horizon's manual documents it. Before promising it, look for the exact call and make sure it isn't marked
**Not on wasm** or native-only.

## Content mods

They can't give a block or item behaviour that its vanilla template doesn't have, and can't redefine a vanilla block or item. Two
mods can't own the same namespace. A recipe or tag with an error is left out and the rest loads.

## Not checked on a device

The examples of this guide were built and checked with the tools, and the Pojarush API ones also run in the test sandbox. None was
run on a phone. How they look, and what keys and screens do, still has to be seen in the game.

## How to ask for a missing feature

Open an issue at https://github.com/WandersTest3/Pojarush_Test3/issues with:

1. **The mod idea** in one sentence and who it is for.
2. **What blocks it**: the exact function or event that is missing (for example "read the player's active potion effects").
3. **The shape you propose**: a function name, its arguments and return value, and the capability that should guard it
   (for example `game::effects() -> list<effect>`, capability `game-read`). Small, read-only additions are the cheapest to add.
4. **What you tried**: the closest existing function and why it is not enough. Look in Horizon's API too.
5. **Is it a new level?** Every new function raises the API level; say which mods would need it.

Additions are added for everyone and never remove or change an old function (see `horizon/docs/api/stability.md`).
