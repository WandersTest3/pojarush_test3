package com.wanderstest3.pojarush

import android.system.Os
import android.system.OsConstants
import java.io.EOFException
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/** Reads a tar, one entry after the other, with the long names of GNU's and of pax's. */
class Tar(private val input: InputStream) {
    class Entry(val name: String, val link: String, val size: Long, val mode: Int, private val type: Char) {
        val isFolder: Boolean get() = type == '5' || isData && name.endsWith('/')
        val isSymbolicLink: Boolean get() = type == '2'
        val isHardLink: Boolean get() = type == '1'
        val isFile: Boolean get() = isData && !isFolder
        internal val isData: Boolean get() = type == '0' || type == '\u0000' || type == '7'
    }

    private val block = ByteArray(BLOCK)
    private val buffer = ByteArray(1 shl 16)
    /** Of the current entry: what wasn't read yet, and what fills its last block. */
    private var left = 0L
    private var filling = 0L

    /** The next entry, whether the last one was read or not; null at the end. */
    fun next(): Entry? {
        skip(left + filling)
        left = 0
        filling = 0
        var name: String? = null
        var link: String? = null
        var size: Long? = null
        while (true) {
            if (!header()) return null
            val length = number(124, 12)
            when (val type = (block[156].toInt() and 0xFF).toChar()) {
                'L' -> name = text(body(length))
                'K' -> link = text(body(length))
                'x' -> pax(body(length)).let {
                    name = it["path"] ?: name
                    link = it["linkpath"] ?: link
                    size = it["size"]?.toLongOrNull() ?: size
                }
                'g' -> body(length)
                else -> {
                    val folder = if (block[257 + 5].toInt() == 0 && field(257, 5) == "ustar") field(345, 155) else ""
                    val entry = Entry(name ?: (if (folder.isEmpty()) "" else "$folder/") + field(0, 100), link ?: field(157, 100), size ?: length, number(100, 8).toInt(), type)
                    if (entry.isData) {
                        left = entry.size
                        filling = padding(left)
                    }
                    return entry
                }
            }
        }
    }

    /** Writes the current entry's file. */
    fun copyTo(out: OutputStream) {
        while (left > 0) {
            val n = input.read(buffer, 0, minOf(left, buffer.size.toLong()).toInt())
            if (n < 0) throw EOFException("The archive ends too soon")
            out.write(buffer, 0, n)
            left -= n
        }
    }

    private fun header(): Boolean {
        var read = 0
        while (read < BLOCK) {
            val n = input.read(block, read, BLOCK - read)
            if (n < 0) return if (read == 0) false else throw EOFException("The archive ends too soon")
            read += n
        }
        if (block.all { it.toInt() == 0 }) return false
        val sum = block.indices.sumOf { if (it in 148..155) 32 else block[it].toInt() and 0xFF }
        if (number(148, 8) != sum.toLong()) throw IOException("The archive is broken")
        return true
    }

    private fun body(length: Long): ByteArray {
        if (length > 1 shl 20) throw IOException("The archive is broken")
        val bytes = ByteArray(length.toInt())
        var read = 0
        while (read < bytes.size) {
            val n = input.read(bytes, read, bytes.size - read)
            if (n < 0) throw EOFException("The archive ends too soon")
            read += n
        }
        skip(padding(length))
        return bytes
    }

    private fun skip(count: Long) {
        var rest = count
        while (rest > 0) {
            val n = input.read(buffer, 0, minOf(rest, buffer.size.toLong()).toInt())
            if (n < 0) throw EOFException("The archive ends too soon")
            rest -= n
        }
    }

    private fun padding(length: Long) = (BLOCK - length % BLOCK) % BLOCK

    private fun field(at: Int, length: Int): String {
        var end = at
        while (end < at + length && block[end].toInt() != 0) end++
        return String(block, at, end - at, Charsets.UTF_8)
    }

    private fun text(bytes: ByteArray) = String(bytes, Charsets.UTF_8).trimEnd('\u0000')

    /** In octal digits, or in binary when they weren't enough. */
    private fun number(at: Int, length: Int): Long {
        if (block[at].toInt() and 0x80 != 0) return (at + 1 until at + length).fold(0L) { n, i -> n shl 8 or (block[i].toLong() and 0xFF) }
        return field(at, length).trim().ifEmpty { "0" }.toLongOrNull(8) ?: throw IOException("The archive is broken")
    }

    /** Lines of `<length> <key>=<value>`, the length counting itself in bytes. */
    private fun pax(bytes: ByteArray): Map<String, String> {
        val found = HashMap<String, String>()
        var at = 0
        while (at < bytes.size) {
            val space = (at until bytes.size).firstOrNull { bytes[it] == ' '.code.toByte() } ?: break
            val length = String(bytes, at, space - at, Charsets.US_ASCII).toIntOrNull() ?: break
            if (length <= space - at || at + length > bytes.size) break
            val line = String(bytes, space + 1, at + length - space - 2, Charsets.UTF_8)
            found[line.substringBefore('=')] = line.substringAfter('=')
            at += length
        }
        return found
    }

    companion object {
        private const val BLOCK = 512

        /** Unpacks [input] under [dest], each entry at the path [map] gives (or not at all). Nothing is written
         * through a link, so a link can't send a later entry outside. [check] stops it by throwing. */
        fun unpack(input: InputStream, dest: File, check: () -> Unit = {}, map: (String) -> String? = { it }) {
            val tar = Tar(input)
            while (true) {
                check()
                val entry = tar.next() ?: break
                val path = map(entry.name.removePrefix("./"))?.trimEnd('/')
                if (path.isNullOrEmpty() || path == ".") continue
                val target = inside(dest, path)
                if (entry.isFolder) {
                    target.mkdirs()
                    continue
                }
                target.parentFile?.mkdirs()
                target.delete()
                when {
                    entry.isSymbolicLink -> Os.symlink(entry.link, target.path)
                    entry.isHardLink -> inside(dest, map(entry.link.removePrefix("./")) ?: continue).copyTo(target, overwrite = true)
                    entry.isFile -> target.outputStream().use { tar.copyTo(it) }
                    else -> continue
                }
                if (!entry.isSymbolicLink) Os.chmod(target.path, entry.mode and 0x1ED or 0x180)
            }
        }

        fun inside(dest: File, path: String): File {
            val parts = path.split('/').filter { it.isNotEmpty() && it != "." }
            if (path.startsWith("/") || parts.any { it == ".." }) throw IOException("Unsafe entry $path")
            var at = dest
            for ((i, part) in parts.withIndex()) {
                at = File(at, part)
                if (i < parts.lastIndex && isLink(at)) throw IOException("Unsafe entry $path")
            }
            return at
        }

        fun isLink(file: File): Boolean = runCatching { OsConstants.S_ISLNK(Os.lstat(file.path).st_mode) }.getOrDefault(false)
    }
}
