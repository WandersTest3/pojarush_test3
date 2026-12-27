# Minecraft Rust menu, frame policy and pack imports

- Home now labels the game Minecraft Rust. This is a label change, not a claim of Java mod compatibility.
- Default-on **Uncapped gameplay FPS** applies on launch to new and existing installs. Horizon's `maxFps:260` sentinel means unlimited, not a 260 cap. The launcher disables VSync, overrides preset battery limits and uses automatic non-VSync presentation where supported. Dynamic-resolution target FPS is not a cap. Users can disable the policy and configure game limits themselves. Display/driver limits, mod hooks, thermal limits and menu/background throttling remain.
- Long archive names keep their extension. Old 96-character extensionless archive names are repaired before launch and in Installed. Existing selected pack IDs and catalog filename mappings migrate without overwriting another file.
- Resource metadata is checked for the engine's pack/description gate before a download is accepted. UTF-8 BOM and trailing comments are accepted. A single wrapped pack at any depth is extracted safely; ambiguous multi-pack bundles are rejected. Re-downloading an existing resource pack enables it again.
- Classic shader wrappers at any depth and native WGSL shaders delivered as ZIPs are normalized. Native identity comes from the manifest. Installed now supports choosing one shader and saving it to `pickedShaderPack`, matching the engine's selection format.
- Extraction rejects traversal, limits expanded bytes/file count, and removes partial output on failure.

Shader work here improves **installation and selection compatibility**, not the GLSL translator. Unsupported OptiFine/Iris features still require engine work; no universal shader/device support is promised. Restart a running game after launcher pack changes.

Regression tests: `:Peak:testDebugUnitTest` covers filenames, archive layouts, metadata, legacy repair, native shader identity, traversal cleanup, frame settings preservation and preset overrides. On-device rendering/FPS validation is still required.
