package com.wanderstest3.pojarush.music

import com.wanderstest3.pojarush.Http
import java.io.File
import java.io.RandomAccessFile
import java.nio.charset.Charset
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject

/** A song's words. [at] is when each line is sung, in milliseconds, or less than 0 when nothing says it. */
data class Lyrics(val lines: List<Line>) {
    data class Line(val at: Long, val text: String)

    val timed: Boolean get() = lines.any { it.at >= 0 }

    /** The line being sung at [position], or -1. */
    fun current(position: Long): Int = if (timed) lines.indexOfLast { it.at in 0..position } else -1

    companion object {
        private val STAMP = Regex("\\[(\\d{1,3}):(\\d{1,2})(?:[.:](\\d{1,3}))?]")
        private val TAG = Regex("^\\[[a-zA-Z#]+:.*]$")

        /** Words as they come: plain, or an LRC file's, with the time of each line before it. */
        fun parse(text: String): Lyrics? {
            val shift = Regex("\\[offset:\\s*([+-]?\\d+)]").find(text)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
            val lines = mutableListOf<Line>()
            for (raw in text.removePrefix("\uFEFF").lines()) {
                val line = raw.trim()
                if (TAG.matches(line)) continue
                val stamps = STAMP.findAll(line).toList()
                // Some files say when each word is sung too.
                val words = line.replace(STAMP, "").replace(Regex("<\\d+:\\d+(?:[.:]\\d+)?>"), "").trim()
                if (stamps.isEmpty()) lines += Line(-1, words) else stamps.forEach { lines += Line(time(it) - shift, words) }
            }
            val timed = lines.any { it.at >= 0 }
            val kept = (if (timed) lines.filter { it.at >= 0 }.sortedBy { it.at } else lines).dropWhile { it.text.isEmpty() && it.at <= 0 }.dropLastWhile { it.text.isEmpty() }
            return if (kept.any { it.text.isNotEmpty() }) Lyrics(kept) else null
        }

        private fun time(m: MatchResult): Long {
            val (minutes, seconds, part) = m.destructured
            return minutes.toLong() * 60_000 + seconds.toLong() * 1000 + (if (part.isEmpty()) 0L else part.padEnd(3, '0').take(3).toLong())
        }
    }
}

/** Finds a song's words: a file the player gave it, what the song itself has inside, and lrclib.net, which anyone may ask. */
object LyricsFinder {
    private const val SITE = "https://lrclib.net/api"
    /** A song nobody had the words of is asked about again after this long. */
    private const val AGAIN = 7 * 24 * 3600_000L

    private fun fileOf(track: Track): File = File(MusicLibrary.words, track.id + ".lrc")
    private fun missing(track: Track): File = File(MusicLibrary.words, track.id + ".none")

    fun kept(track: Track): Lyrics? = fileOf(track).takeIf { it.isFile }?.let { runCatching { Lyrics.parse(it.readText()) }.getOrNull() }

    /** Not on the main thread. */
    fun find(track: Track, online: Boolean): Lyrics? {
        kept(track)?.let { return it }
        runCatching { SongWords.of(track.file) }.getOrNull()?.let(Lyrics::parse)?.let { return it }
        if (!online || missing(track).lastModified() > System.currentTimeMillis() - AGAIN) return null
        val answer = runCatching { ask(track) }.getOrElse { return null }
        val found = answer?.let(Lyrics::parse)
        if (found == null) runCatching { missing(track).writeText("") } else keep(track, answer)
        return found
    }

    fun keep(track: Track, text: String) {
        fileOf(track).writeText(text)
        missing(track).delete()
    }

    fun forget(track: Track) {
        fileOf(track).delete()
        missing(track).delete()
    }

    private fun ask(track: Track): String? {
        val (title, artist) = names(track)
        val exact = if (artist.isEmpty() || track.length <= 0) null else get(
            "$SITE/get".toHttpUrl().newBuilder().addQueryParameter("track_name", title).addQueryParameter("artist_name", artist)
                .addQueryParameter("album_name", track.album).addQueryParameter("duration", (track.length / 1000).toString()).build(),
        )?.let { words(JSONObject(it)) }
        if (exact != null) return exact
        val url = "$SITE/search".toHttpUrl().newBuilder().addQueryParameter("track_name", title)
        if (artist.isNotEmpty()) url.addQueryParameter("artist_name", artist)
        val all = JSONArray(get(url.build()) ?: return null)
        // Another recording of it has the same words, but at other times.
        return (0 until all.length()).map(all::getJSONObject).filter { track.length <= 0 || kotlin.math.abs(it.optDouble("duration") * 1000 - track.length) < 4000 }
            .sortedByDescending { it.optString("syncedLyrics", "").length > 4 }.firstNotNullOfOrNull(::words)
    }

    private fun words(o: JSONObject): String? = listOf("syncedLyrics", "plainLyrics").firstNotNullOfOrNull { key -> if (o.isNull(key)) null else o.optString(key).takeIf { it.isNotBlank() } }

    /** A song without tags is called "Artist - Title" more often than not. */
    internal fun names(track: Track): Pair<String, String> {
        fun clean(text: String) = text.replace(Regex("\\s*[(\\[](?:official|lyric|audio|video|visuali|clipe|hd|4k)[^)\\]]*[)\\]]", RegexOption.IGNORE_CASE), "").replace('_', ' ').trim()
        val title = clean(track.title)
        if (track.artist.isNotEmpty() || " - " !in title) return title to track.artist.trim()
        return title.substringAfter(" - ").trim() to title.substringBefore(" - ").replace(Regex("^\\d+[. ]+"), "").trim()
    }

    /** Null when there is nothing; other problems are thrown, so that they aren't taken for that. */
    private fun get(url: okhttp3.HttpUrl): String? = Http.client.newCall(Request.Builder().url(url).header("User-Agent", "Pojarush (https://github.com/WandersTest3/Pojarush_Test3)").build()).execute().use { r ->
        if (r.code == 404) null else if (r.isSuccessful) r.body.string() else throw java.io.IOException("HTTP ${r.code}")
    }
}

/** The words some songs have inside their own file, as text or as an LRC file's. */
internal object SongWords {
    private const val MOST = 512 * 1024

    fun of(file: File): String? = RandomAccessFile(file, "r").use { f ->
        val head = ByteArray(12)
        if (f.read(head) < 12) return null
        val name = String(head, Charsets.ISO_8859_1)
        when {
            name.startsWith("ID3") -> id3(f, head)
            name.startsWith("fLaC") -> flac(f)
            name.startsWith("OggS") -> ogg(f)
            name.substring(4, 8) == "ftyp" -> mp4(f)
            else -> null
        }
    }

    private fun size(b: ByteArray, at: Int, bits: Int = 8, count: Int = 4): Int = (0 until count).fold(0) { n, i -> (n shl bits) or (b[at + i].toInt() and 0xFF) }

    private fun id3(f: RandomAccessFile, head: ByteArray): String? {
        val version = head[3].toInt()
        val length = size(head, 6, 7)
        var at = 10L
        val short = version == 2
        var plain: String? = null
        while (at < 10 + length - 10) {
            f.seek(at)
            val frame = ByteArray(if (short) 6 else 10)
            f.readFully(frame)
            val id = String(frame, 0, if (short) 3 else 4, Charsets.ISO_8859_1)
            if (frame[0].toInt() == 0) break
            val bytes = if (short) size(frame, 3, count = 3) else size(frame, 4, if (version == 4) 7 else 8)
            if (bytes <= 0 || at + bytes > 10 + length) break
            if (bytes <= MOST && id in setOf("USLT", "ULT", "SYLT", "SLT", "TXXX")) {
                val data = ByteArray(bytes)
                f.readFully(data)
                if (id == "TXXX") own(data)?.let { if (plain == null) plain = it }
                else if (id[0] == 'S') timed(data)?.let { return it } else if (plain == null) plain = untimed(data)
            }
            at += frame.size + bytes
        }
        return plain
    }

    private fun charset(code: Int): Charset = when (code) {
        1 -> Charsets.UTF_16
        2 -> Charsets.UTF_16BE
        3 -> Charsets.UTF_8
        else -> Charsets.ISO_8859_1
    }

    /** Where the text that starts at [from] ends. */
    private fun end(data: ByteArray, from: Int, wide: Boolean): Int {
        var i = from
        while (i < data.size) {
            if (data[i].toInt() == 0 && (!wide || i + 1 < data.size && data[i + 1].toInt() == 0)) return i
            i += if (wide) 2 else 1
        }
        return data.size
    }

    /** A field with a name of its own, which some programs write the words in. */
    private fun own(data: ByteArray): String? {
        val code = data[0].toInt()
        val wide = code == 1 || code == 2
        val stop = end(data, 1, wide)
        val from = stop + if (wide) 2 else 1
        if (from >= data.size || !String(data, 1, stop - 1, charset(code)).lowercase().let { it.startsWith("lyrics") || it in setOf("unsyncedlyrics", "syncedlyrics", "uslt") }) return null
        return String(data, from, data.size - from, charset(code)).trimEnd('\u0000').takeIf { it.isNotBlank() }
    }

    private fun untimed(data: ByteArray): String? {
        val code = data[0].toInt()
        val wide = code == 1 || code == 2
        val from = end(data, 4, wide) + if (wide) 2 else 1
        return if (from < data.size) String(data, from, data.size - from, charset(code)).trimEnd('\u0000').takeIf { it.isNotBlank() } else null
    }

    private fun timed(data: ByteArray): String? {
        val code = data[0].toInt()
        val wide = code == 1 || code == 2
        // Only times in milliseconds are of any use, and only words.
        if (data.size < 8 || data[4].toInt() != 2 || data[5].toInt() !in 1..2) return null
        var at = end(data, 6, wide) + if (wide) 2 else 1
        val out = StringBuilder()
        while (at < data.size) {
            val stop = end(data, at, wide)
            val text = String(data, at, stop - at, charset(code))
            at = stop + if (wide) 2 else 1
            if (at + 4 > data.size) break
            val ms = size(data, at)
            at += 4
            // Words that go on with the same line have no line break before them.
            if (out.isEmpty() || text.startsWith("\n") || text.startsWith("\r")) out.append("\n[%d:%02d.%03d]".format(java.util.Locale.ROOT, ms / 60000, ms / 1000 % 60, ms % 1000))
            out.append(text.trim('\n', '\r'))
        }
        return out.toString().trim().takeIf { it.isNotEmpty() }
    }

    private fun flac(f: RandomAccessFile): String? {
        var at = 4L
        while (true) {
            f.seek(at)
            val head = ByteArray(4)
            f.readFully(head)
            val length = size(head, 1, count = 3)
            if (head[0].toInt() and 0x7F == 4 && length <= MOST * 4) return comments(ByteArray(length).also(f::readFully), 0)
            if (head[0].toInt() and 0x80 != 0) return null
            at += 4 + length
        }
    }

    private fun ogg(f: RandomAccessFile): String? {
        // The comments are the second packet, over as many pages as it needs.
        val packets = mutableListOf(java.io.ByteArrayOutputStream())
        var at = 0L
        while (packets.size < 3) {
            f.seek(at)
            val head = ByteArray(27)
            if (f.read(head) < 27 || head[0] != 'O'.code.toByte()) return null
            val table = ByteArray(head[26].toInt() and 0xFF).also(f::readFully)
            for (part in table) {
                val n = part.toInt() and 0xFF
                val data = ByteArray(n).also(f::readFully)
                packets.last().write(data)
                if (packets.last().size() > MOST * 4) return null
                if (n < 255) packets += java.io.ByteArrayOutputStream()
                if (packets.size == 3) break
            }
            at = f.filePointer
        }
        val data = packets[1].toByteArray()
        return comments(data, if (String(data, 0, minOf(8, data.size), Charsets.ISO_8859_1) == "OpusTags") 8 else 7)
    }

    private fun comments(data: ByteArray, from: Int): String? {
        fun int(at: Int) = (0..3).fold(0) { n, i -> n or ((data[at + i].toInt() and 0xFF) shl (8 * i)) }
        var at = from + 4 + int(from)
        var count = int(at)
        at += 4
        val found = HashMap<String, String>()
        while (count-- > 0 && at + 4 <= data.size) {
            val length = int(at)
            if (length < 0 || at + 4 + length > data.size) break
            val text = String(data, at + 4, length, Charsets.UTF_8)
            found.putIfAbsent(text.substringBefore('=').uppercase(), text.substringAfter('='))
            at += 4 + length
        }
        return listOf("SYNCEDLYRICS", "LYRICS", "UNSYNCEDLYRICS", "UNSYNCED LYRICS").firstNotNullOfOrNull { found[it]?.takeIf(String::isNotBlank) }
    }

    private fun mp4(f: RandomAccessFile): String? {
        /** The inside of the first [name] between [from] and [to]. */
        fun box(name: String, from: Long, to: Long): LongRange? {
            var at = from
            while (at + 8 <= to) {
                f.seek(at)
                val head = ByteArray(8).also(f::readFully)
                val short = size(head, 0).toLong() and 0xFFFFFFFFL
                val length = if (short == 1L) f.readLong() else if (short == 0L) to - at else short
                if (length < 8) return null
                if (String(head, 4, 4, Charsets.ISO_8859_1) == name) return at + (if (short == 1L) 16 else 8)..at + length
                at += length
            }
            return null
        }
        var where = 0L..f.length()
        for (name in listOf("moov", "udta", "meta", "ilst", "\u00A9lyr", "data")) {
            val skip = if (name == "ilst") 4 else 0
            where = box(name, where.first + skip, where.last) ?: return null
        }
        val length = where.last - where.first - 8
        if (length !in 1..MOST.toLong()) return null
        f.seek(where.first + 8)
        return String(ByteArray(length.toInt()).also(f::readFully), Charsets.UTF_8).takeIf { it.isNotBlank() }
    }
}
