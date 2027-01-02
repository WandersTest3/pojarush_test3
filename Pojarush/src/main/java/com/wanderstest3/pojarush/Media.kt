package com.wanderstest3.pojarush

import java.io.File

/** The launcher's pictures and videos (mouse cursors, wallpapers, the menu button's icons,
 * offline skins) live in Android/data, which the gallery does not scan; older versions kept
 * them in the public Pojarush folder. */
object Media {
    private val moved = HashSet<String>()

    /** [name]'s folder in Android/data, with the old public folder's files moved in once. */
    fun privateDir(name: String): File {
        val dir = File(Paths.appData, name)
        moveOld(name, dir)
        return dir.apply { mkdirs() }
    }

    @Synchronized
    fun moveOld(name: String, target: File) {
        if (!moved.add(name)) return
        val canonical = runCatching { target.canonicalPath }.getOrDefault(target.absolutePath)
        listOf(File(Paths.publicRoot, name), File(Paths.sharedRoot, name))
            .filter { it.isDirectory && runCatching { it.canonicalPath }.getOrDefault(it.absolutePath) != canonical }
            .distinctBy { it.absolutePath }
            .forEach { old ->
                runCatching {
                    target.parentFile?.mkdirs()
                    if (!target.exists() && old.renameTo(target)) return@runCatching
                    old.walkTopDown().forEach { f ->
                        val to = File(target, f.relativeTo(old).path)
                        if (f.isDirectory) to.mkdirs() else if (!to.exists()) f.copyTo(to)
                    }
                    old.deleteRecursively()
                }
            }
    }

    /** Keeps the worlds' pictures out of the phone's gallery: Android leaves out every folder with a `.nomedia` in it. */
    fun hideWorlds(context: android.content.Context, saves: File) {
        val mark = File(saves, ".nomedia")
        if (mark.exists()) return
        runCatching {
            saves.mkdirs()
            mark.createNewFile()
            // What the gallery knows already, it looks at again.
            val known = saves.listFiles().orEmpty().map { File(it, "icon.png") }.filter { it.isFile }.map { it.path }
            android.media.MediaScannerConnection.scanFile(context.applicationContext, (known + mark.path).toTypedArray(), null, null)
        }
    }

    /** The same for every world in the launcher's folder. */
    fun hideWorlds(context: android.content.Context) =
        Paths.publicRoot.walkTopDown().maxDepth(5).filter { it.isDirectory && it.name == "saves" }.toList().forEach { hideWorlds(context, it) }

    /** A file a setting remembers from the old public folder, at its place in Android/data. */
    fun relocated(path: String, name: String): String {
        if (path.isEmpty() || File(path).isFile) return path
        val file = File(path)
        if (file.parentFile?.name != name) return path
        val moved = File(privateDir(name), file.name)
        return if (moved.isFile) moved.absolutePath else path
    }
}
