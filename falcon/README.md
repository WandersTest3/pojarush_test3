# Falcon in Pojarush

[Falcon](https://github.com/itarqos5/Falcon) is a Minecraft: Java Edition client written from scratch in C++20 by **Literal
and the Falcon contributors**. Pojarush's **C++** area opens it, under its own name, with their permission.

> Copyright (c) 2026 Literal and the Falcon contributors (https://github.com/itarqos5/Falcon)

Falcon is under the GNU General Public License 3.0 ([`LICENSE`](LICENSE), [`NOTICE`](NOTICE)), and so is everything in this
folder. This is a **modified version**: the source of the library in the APK is Falcon at the commit in [`COMMIT`](COMMIT) with
[`pojarush.patch`](pojarush.patch) applied and [`bridge.cpp`](bridge.cpp) in place of its own way into the app.

| What changes | Why |
|---|---|
| A mouse and keys given by the app (`android.hpp`, `glfw_android.cpp`) | Pojarush's controls and floating menu are drawn over the game |
| Falcon's own touch controls are off (`client.cpp`) | There would be two |
| `bridge.cpp` | The window is Pojarush's (`FalconActivity`), in a process of its own |

Falcon's check that the account owns Minecraft stays as it is: it asks for a Microsoft account with the game.

## Building

```bash
ANDROID_NDK_HOME=... falcon/build.sh arm64-v8a
```

It puts `libfalcon_game.so` in the launcher's `jniLibs` and Falcon's certificates and licence in its assets. Neither is kept in
the repository. It needs an NDK with a complete C++20 library (27 or newer). The workflow **Falcon for phones** does the same.
