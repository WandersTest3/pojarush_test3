# What Minecraft Java needs on a phone

The Pojarush launcher downloads from here what the player's Minecraft: Java Edition versions need: `index.json`
lists it, with the SHA-256 of each file. There is nothing of Mojang's here; the game itself comes from Mojang.

Made by [`java-engine/`](https://github.com/WandersTest3/Pojarush_Test3/tree/main/java-engine) of the branch
`main`, which also has the exact build of each library. The licences are in `licenses/`.

| Folder | What | From | Licence |
|---|---|---|---|
| `jre-8`, `jre-17`, `jre-21`, `jre-25` | OpenJDK 8u482, 17.0.21.1, 21.0.13.1 and 25.0.6 for Android, with DejaVu in the place of the Lucida fonts | [FCL-Team/Android-OpenJDK-Build](https://github.com/FCL-Team/Android-OpenJDK-Build), [OpenJDK](https://github.com/openjdk) | GPL-2.0 with the Classpath Exception; DejaVu's own |
| `natives` | GLFW 3.4 with a platform for Pojarush | [glfw/glfw](https://github.com/glfw/glfw) | zlib |
| | SDL 3.4.22 with a video driver for Pojarush | [libsdl-org/SDL](https://github.com/libsdl-org/SDL) | zlib |
| | LWJGL 3.3.3, 3.4.1 and 3.4.3 | [LWJGL/lwjgl3](https://github.com/LWJGL/lwjgl3) | BSD-3-Clause |
| | LWJGL 2.9.4 with a display for Pojarush | [LWJGL/lwjgl](https://github.com/LWJGL/lwjgl) | BSD-3-Clause |
| | libffi 3.4.6, 3.5.2 and 3.8.0 | [libffi/libffi](https://github.com/libffi/libffi) | MIT |
| | FreeType 2.13.2 and 2.15.0 | [freetype/freetype](https://github.com/freetype/freetype) | FreeType License |
| | JNA 5.19.1, 5.13.0, 4.4.0 | [java-native-access/jna](https://github.com/java-native-access/jna) | Apache-2.0 or LGPL-2.1 or later |
| | Caciocavallo 1.10 | [CaciocavalloSilano/caciocavallo](https://github.com/CaciocavalloSilano/caciocavallo) | GPL-2.0 with the Classpath Exception |
| | OpenAL Soft 1.24.3 | [kcat/openal-soft](https://github.com/kcat/openal-soft) | LGPL-2.0 or later |
| `shaders` | shaderc v2026.3, with glslang and SPIRV-Tools | [google/shaderc](https://github.com/google/shaderc) | Apache-2.0 and others |
| | SPIRV-Cross 1.4.357.0 | [KhronosGroup/SPIRV-Cross](https://github.com/KhronosGroup/SPIRV-Cross) | Apache-2.0 |
| `mobileglues` | MobileGlues 2.0.1 (`e341beb`) | [MobileGL-Dev/MobileGlues](https://github.com/MobileGL-Dev/MobileGlues) | LGPL-2.1 |
| | SimpleFPEWrapper (`566fb5f`) | [MobileGL-Dev/SimpleFPEWrapper](https://github.com/MobileGL-Dev/SimpleFPEWrapper) | LGPL-3.0 |
| `krypton` | NG-GL4ES, Krypton Wrapper (`6e153a1`) | [BZLZHH/NG-GL4ES](https://github.com/BZLZHH/NG-GL4ES) | MIT |
| `gl4es` | GL4ES (`afa2a34`) | [ptitSeb/gl4es](https://github.com/ptitSeb/gl4es) | MIT |
| `ltw` | LTW (`ec0e899`) | [artdeell/LTW](https://github.com/artdeell/LTW) | LGPL-3.0 |
| `zink` | Mesa 23.0.4 with Zink and Kopper, built by AngelAuraMC | [AngelAuraMC/amethyst-prebuilt-libraries](https://github.com/AngelAuraMC/amethyst-prebuilt-libraries), [Mesa](https://gitlab.freedesktop.org/mesa/mesa) | MIT |

The Horizon engines of other Minecraft versions (`rust-26.3`) are built from the branch `engine-26.3`:
LGPL-3.0-or-later, by the [Horizon](https://github.com/horizon-rust/horizon) contributors, with Pojarush's changes.
