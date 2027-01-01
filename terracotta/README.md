# Terracotta in Pojarush

[Terracotta](https://github.com/burningtnt/Terracotta) (陶瓦联机), by **burningtnt and its contributors**, lets friends play in
each other's worlds over the internet: who opens the world gets a code, and who types it joins. It is built on
[EasyTier](https://github.com/EasyTier/EasyTier), and finds the players through EasyTier's public nodes.

Terracotta is under the GNU Affero General Public License 3.0 or later, and so is everything in this folder
([`LICENSE`](LICENSE)). **Pojarush itself isn't part of it, nor linked to it**: this folder is a small program of its own
(`Main.java`) that loads Terracotta's library, unmodified, in a process of its own. Pojarush starts that program and talks to
it in lines of text, as its description says.

| What | Where it comes from |
|---|---|
| `libterracotta.so` | Terracotta's Android build, unmodified, downloaded the first time a player asks for it from the copy FoldCraftLauncher keeps, and checked against a fixed SHA-256 (`Terracotta.kt`) |
| `assets/terracotta/terracotta.jar` | This folder, built by the task `buildTerracotta` of `Pojarush/build.gradle.kts` |

Android's Terracotta asks for a VPN. This program gives it none: Terracotta already runs EasyTier without one (`no_tun`), and
the game reaches the other player's world through a port of the phone itself.
