package com.wanderstest3.pojarush.horizon

import android.util.Log
import com.wanderstest3.pojarush.Nbt
import com.wanderstest3.pojarush.javaedition.JavaFiles
import com.wanderstest3.pojarush.javaedition.Mojang
import java.io.File

/** The game folders of the Minecrafts in Rust: worlds, packs, settings and mods, all of each one's own since
 * 3.0.6. Before, only their mods were apart. */
object RustFolders {
    private const val SPARE = 512L * 1024 * 1024
    /** What isn't copied: the worlds are chosen one by one, and the rest is of the game that made it. */
    private val LEFT = setOf("mods", "mods-26.3", "saves", "logs", "crash-reports", "screenshots", "horizon-mods.txt", "horizon-mods-26.3.txt", "horizon-mods-26.4.1.txt")

    /** Gives 26.3 its folder, once, with what it had while it shared the other's. Who opens the game meanwhile waits.
     * A storage that refuses a step doesn't stop the launcher: the rest is done the next time it opens. */
    @Synchronized
    fun split() {
        runCatching { split(HorizonManager.publicRoot, HorizonManager.version, RustVersion.entries.filter { HorizonManager.wasPrepared(it) }) }
            .onFailure { Log.w("Pojarush", "The Rust versions' folders", it) }
    }

    /** In [root], where each has its folder, with the version that was [chosen] and those that were [prepared]. Every
     * step leaves the player's files whole where they were or where they go, for the launcher to be closed at any. */
    internal fun split(root: File, chosen: RustVersion, prepared: Collection<RustVersion>) {
        // Beside the folders, which move together to another storage.
        val marker = File(root, ".pojarush-folders")
        if (marker.isFile) return
        val old = RustVersion.V26_3
        val now = RustVersion.newest
        val shared = File(root, now.gameFolder)
        val own = File(root, old.gameFolder)
        val split = shared.isDirectory && (old in prepared || File(shared, "mods-26.3").isDirectory)
        if (split) {
            // The list in use was the chosen version's, and the other's waited under its name.
            val lists = listOf(own to old, shared to now).map { (folder, version) ->
                File(folder, "horizon-mods.txt") to File(shared, if (chosen == version) "horizon-mods.txt" else "horizon-mods-${version.game}.txt").takeIf { it.isFile }?.readText()
            }
            // For who only played 26.3 everything is its, but the other's mods.
            if (now !in prepared && !own.exists() && shared.renameTo(own)) merge(File(own, "mods"), File(shared, "mods"))
            else {
                val coming = File(root, ".${old.gameFolder}")
                coming.deleteRecursively()
                copy(shared, coming)
                merge(coming, own)
            }
            for (folder in listOf(shared, own)) merge(File(folder, "mods-26.3"), File(own, "mods"))
            lists.forEach { (file, text) -> if (text != null) file.apply { parentFile?.mkdirs() }.writeText(text) else file.delete() }
        }
        root.mkdirs()
        marker.writeText("1")
        if (split) for (folder in listOf(shared, own)) for (version in listOf(old, now)) File(folder, "horizon-mods-${version.game}.txt").delete()
    }

    /** Copies the settings and the packs, and the worlds that 26.3 can still open; the other version keeps them all. */
    private fun copy(from: File, to: File) {
        to.mkdirs()
        val worlds = File(from, "saves").listFiles { f -> f.isDirectory }.orEmpty().filter { world -> gameOf(world).let { it.isEmpty() || Mojang.compare(it, RustVersion.V26_3.game) <= 0 } }
        for (file in from.listFiles().orEmpty().filter { it.name !in LEFT } + worlds) {
            if (from.usableSpace - JavaFiles.sizeOf(file) < SPARE) continue
            val target = File(to, file.relativeTo(from).path)
            target.parentFile?.mkdirs()
            runCatching { if (!file.copyRecursively(target, overwrite = true)) target.deleteRecursively() }.onFailure { target.deleteRecursively() }
        }
    }

    /** The Minecraft that last saved [world], or empty. */
    fun gameOf(world: File): String = runCatching {
        val data = (Nbt.Document.open(File(world, "level.dat")).root as Nbt.Cmp).v["Data"] as Nbt.Cmp
        ((data.v["Version"] as Nbt.Cmp).v["Name"] as Nbt.Str).v
    }.getOrDefault("")

    /** Moves what [from] holds into [to] without writing over anything there. */
    fun merge(from: File, to: File) {
        if (!from.isDirectory) return
        if (!to.exists() && to.parentFile?.let { it.isDirectory || it.mkdirs() } == true && from.renameTo(to)) return
        from.listFiles().orEmpty().forEach { f ->
            val target = File(to, f.name)
            when {
                f.isDirectory -> { target.mkdirs(); merge(f, target) }
                !target.exists() -> if (!f.renameTo(target)) runCatching { f.copyTo(target) }
            }
        }
        from.deleteRecursively()
    }
}
