package com.wanderstest3.pojarush.horizon

import com.wanderstest3.pojarush.Http
import com.wanderstest3.pojarush.javaedition.JavaModrinth

/** Modrinth's resource packs and shaders for the game in Rust. */
object Modrinth {
    fun install(kind: PackKind, release: JavaModrinth.Release, of: RustVersion, progress: (Long, Long) -> Unit): PackEntry {
        HorizonManager.ensureFolders()
        return GameFiles.install(kind, release.file, of) { out ->
            Http.download(release.url, out, release.size, "SHA-512", release.sha512) { progress((it * release.size).toLong(), release.size) }
        }
    }
}
