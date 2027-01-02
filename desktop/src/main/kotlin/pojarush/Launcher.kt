// What the launcher's shared code calls that a PC does its own way, or has no use for.
package com.wanderstest3.pojarush

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.wanderstest3.pojarush.desktop.Places
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption

object PojarushApp {
    /** Only the phone's launcher has processes of its own for the games. */
    const val process = ""
    const val inGame = false
}

object Paths {
    val privateRoot: File = File(Places.files, "pojarush").apply { mkdirs() }
    val publicRoot: File = Places.home
    val cache: File = Places.cache
    val nativeDir: File = Places.games
    val runtimes: File get() = File(privateRoot, "runtimes")

    val appData: File get() = Places.files

    fun hasStorageAccess(context: Context) = true
}

/** The gallery that worlds are hidden from on a phone isn't here. */
object Media {
    fun hideWorlds(context: Context, saves: File) {}
    fun moveOld(name: String, target: File) {}
    fun privateDir(name: String): File = File(Places.files, name).apply { mkdirs() }
}

object Pictures {
    fun sample(longest: Int, side: Int): Int {
        var sample = 1
        while (longest / (sample * 2) >= side) sample *= 2
        return sample
    }

    fun decode(file: File, side: Int): Bitmap? = runCatching { file.readBytes() }.getOrNull()?.let { decode(it, side) }

    fun decode(bytes: ByteArray, side: Int): Bitmap? {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
        options.inSampleSize = sample(maxOf(options.outWidth, options.outHeight), side)
        options.inJustDecodeBounds = false
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
    }

    fun size(file: File): Pair<Int, Int>? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        return if (bounds.outWidth > 0) bounds.outWidth to bounds.outHeight else null
    }
}

/** A phone needs a notification for what goes on without the launcher on the screen; a PC lets it. */
abstract class KeepAliveService : android.app.Service() {
    protected abstract val notificationId: Int
    protected abstract val title: Int
    protected abstract val body: Int

    companion object {
        fun start(context: Context, service: Class<out KeepAliveService>) {}
        fun stop(context: Context, service: Class<out KeepAliveService>) {}
    }
}

abstract class PrepareKeepAliveService : KeepAliveService()
abstract class ModCompileKeepAliveService : KeepAliveService()

object LinkOpener {
    fun open(context: Context, address: String) {
        if (address.startsWith("https://") || address.startsWith("http://")) context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(address)))
    }
}

/** Google keeps a phone's launcher ID from being lost; here it stays in the launcher's folder. */
object GoogleAccount {
    const val signedIn = false
}

/** Archives of Linux's, which hold links: a PC with Windows gets copies. */
object Tar {
    fun unpack(input: InputStream, folder: File) {
        val root = folder.canonicalFile
        val links = ArrayList<Pair<File, String>>()
        val header = ByteArray(512)
        var long: String? = null
        fun field(at: Int, length: Int) = String(header, at, length, Charsets.UTF_8).substringBefore('\u0000')
        while (input.readNBytes(header, 0, 512) == 512 && header.any { it != 0.toByte() }) {
            val size = field(124, 12).trim().ifEmpty { "0" }.toLong(8)
            val kind = header[156].toInt().toChar()
            val name = long ?: (if (field(257, 5) == "ustar" && field(345, 155).isNotEmpty()) field(345, 155) + "/" else "") + field(0, 100)
            val content = { input.readNBytes(size.toInt()).also { input.skipNBytes((512 - size % 512) % 512) } }
            long = null
            when (kind) {
                'L' -> long = String(content(), Charsets.UTF_8).substringBefore('\u0000')
                else -> {
                    val target = File(root, name).canonicalFile
                    if (target != root && !target.path.startsWith(root.path + File.separator)) throw IOException(name)
                    when (kind) {
                        '5' -> target.mkdirs()
                        '2' -> links += target to field(157, 100)
                        '0', '\u0000' -> {
                            target.parentFile.mkdirs()
                            var left = size
                            val buffer = ByteArray(64 * 1024)
                            target.outputStream().use { out ->
                                while (left > 0) {
                                    val n = input.read(buffer, 0, minOf(left, buffer.size.toLong()).toInt())
                                    if (n < 0) throw IOException("The archive ends too soon")
                                    out.write(buffer, 0, n)
                                    left -= n
                                }
                            }
                            input.skipNBytes((512 - size % 512) % 512)
                        }
                        else -> input.skipNBytes((size + 511) / 512 * 512)
                    }
                }
            }
        }
        for ((link, to) in links) File(link.parentFile, to).takeIf { it.isFile }?.let { Files.copy(it.toPath(), link.toPath(), StandardCopyOption.REPLACE_EXISTING) }
    }
}
