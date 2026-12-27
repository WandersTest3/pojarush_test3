# Peak launcher: performance and UI review

## Scope

This pass focuses on the existing native Android/Compose performance page and its path into Horizon graphics settings. It does not replace the renderer or claim measured FPS gains. Original project credits and licensing remain unchanged.

## Findings

- `PerformancePresets` merges launcher-owned keys into `horizon-graphics.txt` through `GameDefaults.folder()`. The same preset values are available to the in-game overlay. Existing saved preset maps are retained; selecting a preset again opts into its revised values.
- Previously, persisted JSON was filtered by key only. Invalid values, including `targetFps:NaN`, could reach the Compose slider and graphics file. Values are now checked against the launcher's supported engine settings; invalid entries fall back to Balanced values, and invalid new edits are rejected.
- Horizon uses `targetFps` as a dynamic-resolution timing target (`dynamic_resolution.rs`, `frame_autotune.rs`), not the `maxFps` limit in `options.txt`. The new dashboard explains this distinction. A higher target does not itself create more frames.
- FPS and PvP previously forced GPU culling on. Their revised presets request `auto`, allowing the engine's existing eligibility and tuning logic to decide. The advanced switch also enables automatic mode. This is a compatibility/tuning improvement, not proof that automatic culling is faster on every GPU.
- The shipped render distance is already only two chunks. Reducing it further is not a useful blanket recommendation. CPU load, shaders, GPU timing, resolution, driver support and thermal throttling all need device measurements before renderer changes.

## UI changes

- Preset chooser followed by an active-configuration summary.
- Framerate and image-quality controls appear before advanced culling settings.
- Advanced controls collapse by default, with their visibility saved across configuration changes.
- Preset tiles expose selected radio-button semantics to accessibility services.
- Upscaling labels use Android string resources rather than hard-coded English.
- Copy avoids guaranteed framerate or visibility claims. New strings currently use the English fallback until translated.

## Verification

Added `PerformancePresetsTest` covering preset validity, unknown keys, invalid enums, non-finite/out-of-range FPS, legacy GPU values and mixed valid/invalid maps.

Attempted `./gradlew :Pojarush:testDebugUnitTest` in the workspace; it cannot start because Java/JAVA_HOME is absent. A full Android build additionally needs the SDK and preparation bundle described in `docs/building.md`. Compilation, instrumented UI checks and device performance measurements remain outstanding.

## Device acceptance and benchmark plan

1. Run the JVM tests and assemble a debug APK in the configured Android build environment.
2. Open Performance on a narrow phone and tablet, including large font sizes. Verify preset selection announcements, scrolling, advanced expansion and rotation.
3. Select each preset, restart the game and inspect `horizon-graphics.txt`. Confirm unrelated personal settings remain intact. Re-test live preset selection through the overlay.
4. Use the same world, position, camera path, resolution, resource packs and shader state for each comparison. Warm chunks first. Keep brightness, refresh rate and power mode constant.
5. Capture repeated runs of at least five minutes per preset: median FPS, 1% low FPS, frame-time p95/p99, temperature and battery drain. Include at least one lower-end and one higher-end Android GPU.
6. Compare GPU culling auto/on/off separately. Test dynamic resolution on/off at achievable targets such as 60 or 90 FPS. Check image clarity and entity popping as well as speed.
7. Only report improvements supported by those measurements; distinguish sustained performance from short cold-device bursts.
