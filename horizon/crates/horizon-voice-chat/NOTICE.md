Voice Chat engine

The code in `src/engine/`, the GUI textures in `assets/voice_chat/textures/gui/` and the
Simple Voice Chat client logic come from the `voice_chat` mod 1.0.3 by JKearnsl
(https://github.com/JKearnsl/voice-chat), licensed under the MIT License. See `LICENSE`.

`opus-rs/` is a vendored pure-Rust Opus implementation, licensed under the BSD-3-Clause License.
See `COPYING.OPUS`.

Pojarush integrates this engine through the native hooks of the game client
(`horizon-client/src/game/voice_chat.rs`). The authorship and license of the original work are
unchanged.
