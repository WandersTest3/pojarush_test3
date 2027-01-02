package com.wanderstest3.pojarush.horizon

import android.util.Log
import com.wanderstest3.pojarush.Nbt
import com.wanderstest3.pojarush.javaedition.JavaFiles
import com.wanderstest3.pojarush.javaedition.Mojang
import java.io.File

/** The game folders of the Minecrafts in Rust: worlds, packs, settings and mods, all of each one's own since
 * 3.0.6. Before, only their mods were apart. */
object RustFolders {
    private const val DONE = "2"
    /** 26.4.1's folder until 5.0.1, which before 3.0.6 was both versions'. */
    private const val SHARED = "game"
    private const val SPARE = 512L * 1024 * 1024
    /** What isn't copied: the worlds are chosen one by one, and the rest is of the game that made it. */
    private val LEFT = setOf("mods", "mods-26.3", "saves", "logs", "crash-reports", "screenshots", "horizon-mods.txt", "horizon-mods-26.3.txt", "horizon-mods-26.4.1.txt")

    /** Gives 26.3 its folder, once, with what it had while it shared the other's. Who opens the game meanwhile waits.
     * A storage that refuses a step doesn't stop the launcher: the rest is done the next time it opens. */
    @Synchronized
    fun split() {
        runCatching { split(HorizonManager.publicRoot, HorizonManager.version, RustVersion.entries.filter { HorizonManager.wasPrepared(it) }) }
            .onFailure { Log.w("Pojarush", "The Rust versions' folders", it) }
        runCatching { name(HorizonManager.publicRoot) }.onFailure { Log.w("Pojarush", "26.4.1's folder", it) }
    }

    /** Gives 26.4.1's folder its version's name, as 26.3's has. */
    internal fun name(root: File) = merge(File(root, SHARED), File(root, RustVersion.newest.gameFolder))

    /** In [root], where each has its folder, with the version that was [chosen] and those that were [prepared]. Every
     * step leaves the player's files whole where they were or where they go, for the launcher to be closed at any. */
    internal fun split(root: File, chosen: RustVersion, prepared: Collection<RustVersion>) {
        // Beside the folders, which move together to another storage.
        val marker = File(root, ".pojarush-folders")
        val old = RustVersion.V26_3
        val now = RustVersion.newest
        val shared = File(root, SHARED)
        val own = File(root, old.gameFolder)
        if (marker.isFile) {
            if (marker.readText().trim() != "1") return
            restore(shared, own, now in prepared, marker.lastModified())
            marker.writeText(DONE)
            return
        }
        val split = shared.isDirectory && (old in prepared || File(shared, "mods-26.3").isDirectory)
        if (split) {
            // The list in use was the chosen version's, and the other's waited under its name.
            val lists = listOf(own to old, shared to now).map { (folder, version) ->
                File(folder, "horizon-mods.txt") to File(shared, if (chosen == version) "horizon-mods.txt" else "horizon-mods-${version.game}.txt").takeIf { it.isFile }?.readText()
            }
            // For who only played 26.3 everything is its. The other's mods stay, where 26.3's were already apart:
            // until 3.0.5 both had the one `mods`.
            val apart = File(shared, "mods-26.3").isDirectory
            if (now !in prepared && !own.exists() && shared.renameTo(own)) { if (apart) merge(File(own, "mods"), File(shared, "mods")) }
            else {
                val coming = File(root, ".${old.gameFolder}")
                coming.deleteRecursively()
                copy(shared, coming)
                if (!apart) runCatching { File(shared, "mods").copyRecursively(File(coming, "mods"), overwrite = true) }
                merge(coming, own)
            }
            for (folder in listOf(shared, own)) merge(File(folder, "mods-26.3"), File(own, "mods"))
            lists.forEach { (file, text) -> if (text != null) file.apply { parentFile?.mkdirs() }.writeText(text) else file.delete() }
        }
        root.mkdirs()
        marker.writeText(DONE)
        if (split) for (folder in listOf(shared, own)) for (version in listOf(old, now)) File(folder, "horizon-mods-${version.game}.txt").delete()
    }

    /** 3.0.6 left 26.3's mods in the other's folder for who came from 3.0.4 or before, where both had the one: what
     * was there when it [split] them goes back. With both in use, only the mods that 26.3's list knows, as copies. */
    private fun restore(shared: File, own: File, both: Boolean, split: Long) {
        val mods = File(own, "mods")
        if (!own.isDirectory || mods.list().orEmpty().isNotEmpty()) return
        val listed = File(own, "horizon-mods.txt").takeIf { it.isFile }?.readLines().orEmpty().map { it.trim() }.filter { it.startsWith("mod.") }.map { it.removePrefix("mod.").substringBeforeLast(':') }
        for (file in File(shared, "mods").listFiles().orEmpty()) {
            if (file.lastModified() > split) continue
            val target = File(mods.apply { mkdirs() }, file.name)
            if (!both) { if (!file.renameTo(target)) file.copyRecursively(target, overwrite = true) }
            else if (ModPackage.read(file)?.id?.let { it in listed } == true) file.copyRecursively(target, overwrite = true)
        }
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
