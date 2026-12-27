# Minecraft Java on the phone

What runs Minecraft: Java Edition (the *Java* area of the launcher) is in two places:

- `Pojarush/src/main/java/com/wanderstest3/pojarush/javaedition/`: versions, mod loaders, accounts, how a game
  starts, and `JavaGameActivity`, the screen it runs on.
- this folder: the native side, built by `build.sh` and packed by `pack_parts.py` for the branch
  [`java`](https://github.com/WandersTest3/Pojarush_Test3/tree/java), from where the launcher downloads what
  the player's versions need.

| Folder | What it is |
|---|---|
| `bridge/` | `libpojarush_java.so`: starts the Java virtual machine and is the window, keyboard, mouse, EGL and Vulkan surface that the libraries below share |
| `driver/` | `libpojarush_vulkan.so`: Android's Vulkan with another driver under it (`VulkanDrivers.kt`), for both games |
| `open/` | `xdg-open`, with which the game asks for a link or a folder |
| `glfw/` | the phone as a platform of GLFW 3.4 (Minecraft 1.13 to 26.2) |
| `sdl/` | the phone as a video driver of SDL 3 (Minecraft 26.3 and newer) |
| `lwjgl2/` | the phone as LWJGL 2.9.4's display, keyboard and mouse (Minecraft up to 1.12.2) |
| `lwjgl/` | what LWJGL 3's natives miss in Android's C library |
| `java8/` | how Java 8 finds the phone's name servers |
| `mesa/` | the four functions Mesa takes from a library that Android keeps to itself |

## Building

```sh
ANDROID_NDK_HOME=/path/to/ndk ./java-engine/build.sh out bridge glfw sdl lwjgl
ABIS="arm64-v8a" ANDROID_NDK_HOME=/path/to/ndk ./java-engine/build.sh out mobileglues
```

`.github/workflows/java-engine.yml` builds all of it. `pack_java.py` makes the Java runtimes out of the ones of
[FCL-Team/Android-OpenJDK-Build](https://github.com/FCL-Team/Android-OpenJDK-Build), and `pack_parts.py` puts
everything together, with `index.json`, for the branch `java`. The launcher carries a copy of that list in
`Pojarush/src/main/assets/java/index.json`: change both together.

The code of this folder was written for Pojarush. The libraries it builds are their authors', under the licences in
`licenses/`, which the launcher shows too.
