# Performance presets (Sodium-style)

`Peak` ships a set of ready-made performance presets inspired by
[Sodium](https://github.com/CaffeineMC/sodium-fabric) and the Horizon engine's own graphics
toggles. They trade visual quality for frames per second so the game runs on more phones, and
they are grouped the way players actually pick them:

| Preset | Use it when |
|---|---|
| **FPS Boost** | You want the most frames while keeping the game playable. Good default for most phones. |
| **PvP** | Competitive play: lowest input latency, a clear uncluttered view, native resolution for crisp hitboxes, no frame generation. |
| **Balanced** | Daily play: light clouds and weather, mid render distance, no upscaling. |
| **Survival** | Long sessions where you want it to look nice: clouds, weather, fog, longer view. |
| **Low End** | A weak phone: tiny resolution, few chunks, no effects, FSR upscaling, battery mode. |
| **Low RAM** | A phone short on memory: small texture/PBR budgets, block-entity caches off, fewer workers. |

## How it works

The presets live in `Pojarush/src/main/assets/performance-presets.json`. Each preset is a
`graphics` map (overrides for `horizon-graphics.txt`) and an `options` map (overrides for
Minecraft's `options.txt`). `PerformancePresets.kt` reads that file and, when a preset is
chosen, writes the overrides into the live game settings in `horizon/game/`.

Applying a preset only touches the keys it lists, so any setting the player changed by hand
afterwards is kept — a preset is a starting point, not a lock. Applying the same preset twice
is a no-op.

## In the UI (Graphics page)

The **Graphics** page shows a "Performance preset" card (`PerformancePresetSettings` in
`SettingsUi.kt`, drawn above Resolution and Graphics API). It:

1. lists `PerformancePresets.list(context)` as chips (name + the selected preset's description);
2. on selection, calls `PerformancePresets.apply(context, id)` and remembers the choice in
   `PerformancePresets.select(...)` (SharedPreferences `pojarush_presets`), so the chip shows
   as selected next time;
3. renders only while the game is prepared (`HorizonManager.isPrepared()`), because the live
   `options.txt` / `horizon-graphics.txt` only exist after preparation.

The changes take effect the next time the game starts (Minecraft rewrites `options.txt` when
it exits), which the card's hint says.

## Tuning the presets

Edit `performance-presets.json` directly. The keys mirror the engine's own files:

- `horizon-graphics.txt`: `resolutionScale`, `upscaling` (`native`/`fsr`/`xess`),
  `dynamicResolution`, `targetFps`, `entityCulling` (`off`/`hidden`), `leafCulling`
  (`off`/`fast`/`hidden`), `farDetail` (`full`/`low`), `lodDistance`, `workers`, `gpuCulling`,
  `batchTranslucent`, `particleCulling`, `fog`, `weather`, `sky`, `batteryMode`, …
- `options.txt`: `renderDistance`, `simulationDistance`, `particles` (`0` minimal / `1`
  decreased / `2` all), `entityShadows`, `renderClouds`, `mipmapLevels`, `ao`,
  `biomeBlendRadius`, `maxFps`, `enableVsync`, `fov`, …

Keep `preset:custom` on every graphics preset so the engine does not re-apply its own preset
over your overrides.
