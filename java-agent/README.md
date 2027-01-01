# The other players, in Minecraft Java

A Java agent the launcher starts Minecraft Java with. It shows the skins and capes of players without an account, and an icon
beside the name of who plays with Pojarush or Cryogenic Launcher. It works from 1.7.10 on, with any mod loader and with none.

- **`ClassFile`** reads a class as the loader gets it and puts a method around another: the one that is there gets another name,
  and the new one calls it and lets the launcher see what it gave. The code that is there doesn't change.
- **`Agent`** finds the methods. The game's names change with each version and loader, so it looks at what a method does: the
  one of the player's class that puts the team's color on the name, for example. A class that isn't as expected is left alone.
- **`Hooks`** is what they call: the textures of a profile that came without any (`MinecraftSessionService`), and the names
  over the heads and in the list. Whatever goes wrong there, the game goes on with what it had.
- **`Players`** asks the backend ([backend/README.md](../backend/README.md#the-players)) for the names it sees, many at once.

The icons are letters of the game's font that nobody uses (`U+E9A1` to `U+E9A3`). `Players.kt` in the launcher adds their
pictures to the list of the game's files, and writes this agent's settings.

Cryogenic Launcher marks its players in the byte that says which parts of a skin are shown, which every server passes on. Its
icons (`Pojarush/src/main/assets/java/players/cryogenic*.png`) were made by RussoViller, who allowed Pojarush to use them.

The launcher's build compiles it for Java 8 (`buildAgent` in `Pojarush/build.gradle.kts`). There are no libraries.
