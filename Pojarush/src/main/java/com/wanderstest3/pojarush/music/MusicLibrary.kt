package com.wanderstest3.pojarush.music

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.wanderstest3.pojarush.Pictures
import com.wanderstest3.pojarush.javaedition.JavaFiles
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile

/** A song, by the name of its file. */
data class Track(val file: File, val title: String, val artist: String, val album: String, val length: Long, /** Its picture, or null when it has none. */ val cover: File?) {
    val id: String get() = file.name
}

data class Playlist(val id: String, val name: String, val tracks: List<String>)

/** The player's songs and playlists, which the launcher and the games share: the songs in a folder of the app's, and
 * what is known of them in `library.json`. */
object MusicLibrary {
    private val extensions = setOf("mp3", "ogg", "oga", "wav", "m4a", "aac", "flac", "opus")
    /** The playlist that every player has: the songs whose heart was touched. */
    const val FAVORITES = "favorites"
    private const val COVER = 640

    var tracks by mutableStateOf<List<Track>>(emptyList())
        private set
    var playlists by mutableStateOf<List<Playlist>>(emptyList())
        private set
    var favorites by mutableStateOf<List<String>>(emptyList())
        private set

    private lateinit var root: File
    private val songs: File get() = File(root, "menu_music").apply { mkdirs() }
    private val own: File get() = File(root, "music").apply { mkdirs() }
    private val covers: File get() = File(own, "covers").apply { mkdirs() }
    /** The songs' words that were found or given (LyricsFinder). */
    internal val words: File get() = File(own, "words").apply { mkdirs() }
    private val book: File get() = File(own, "library.json")

    private fun files(): List<File> = songs.listFiles().orEmpty().filter { it.isFile && it.extension.lowercase() in extensions }.sortedBy { it.name.lowercase() }

    /** Whether there is any song, without reading what they are. */
    fun any(context: Context): Boolean {
        root = context.applicationContext.filesDir
        return files().isNotEmpty()
    }

    /** Reads the library, and looks into the songs it doesn't know yet. Not on the main thread. */
    @Synchronized
    fun load(context: Context) {
        root = context.applicationContext.filesDir
        val known = read().optJSONObject("tracks") ?: JSONObject()
        val fresh = files().filter { !known.has(it.name) }.associate { it.name to describe(it) }
        if (fresh.isNotEmpty()) change { o -> fresh.forEach { (name, about) -> o.objectOf("tracks").put(name, about) } } else show(read())
    }

    private fun read(): JSONObject = runCatching { JSONObject(book.readText()) }.getOrDefault(JSONObject())

    private fun JSONObject.objectOf(key: String) = optJSONObject(key) ?: JSONObject().also { put(key, it) }
    private fun JSONArray?.strings(): List<String> = (0 until (this?.length() ?: 0)).map { this!!.getString(it) }

    /** Changes the library as it is now: the launcher and a game may both have it open. */
    @Synchronized
    private fun change(what: (JSONObject) -> Unit) {
        val o = RandomAccessFile(File(own, ".lock"), "rw").use { lock ->
            lock.channel.lock().use {
                read().also { o ->
                    what(o)
                    val temp = File(own, ".library.part")
                    temp.writeText(o.toString())
                    if (!temp.renameTo(book)) throw IOException("The music library could not be kept")
                }
            }
        }
        show(o)
    }

    private fun show(o: JSONObject) {
        val about = o.optJSONObject("tracks") ?: JSONObject()
        val all = files().map { file ->
            val a = about.optJSONObject(file.name) ?: JSONObject()
            Track(file, a.optString("title").ifEmpty { file.nameWithoutExtension }, a.optString("artist"), a.optString("album"), a.optLong("length"), a.optString("cover").takeIf { it.isNotEmpty() }?.let { File(covers, it) }?.takeIf { it.isFile })
        }
        val there = all.mapTo(HashSet()) { it.id }
        tracks = all.sortedBy { it.title.lowercase() }
        favorites = o.optJSONArray(FAVORITES).strings().filter { it in there }
        playlists = (0 until (o.optJSONArray("playlists")?.length() ?: 0)).map { o.getJSONArray("playlists").getJSONObject(it) }
            .map { Playlist(it.getString("id"), it.getString("name"), it.optJSONArray("tracks").strings().filter { id -> id in there }) }
    }

    /** What a song's own file says of it, and its picture, kept smaller beside the library. */
    private fun describe(file: File): JSONObject {
        val about = JSONObject()
        val reader = MediaMetadataRetriever()
        try {
            reader.setDataSource(file.path)
            fun put(key: String, field: Int) = reader.extractMetadata(field)?.trim()?.takeIf { it.isNotEmpty() }?.let { about.put(key, it) }
            put("title", MediaMetadataRetriever.METADATA_KEY_TITLE)
            put("artist", MediaMetadataRetriever.METADATA_KEY_ARTIST)
            put("album", MediaMetadataRetriever.METADATA_KEY_ALBUM)
            about.put("length", reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L)
            reader.embeddedPicture?.let { Pictures.decode(it, COVER) }?.let { about.put("cover", keep(it)) }
        } catch (_: Exception) {
            // It is in the list by its file's name.
        } finally {
            runCatching { reader.release() }
        }
        return about
    }

    private fun keep(picture: Bitmap): String {
        val name = java.util.UUID.randomUUID().toString().take(13) + ".jpg"
        File(covers, name).outputStream().use { picture.compress(Bitmap.CompressFormat.JPEG, 88, it) }
        return name
    }

    /** Copies the song at [uri] into the library and gives its title. */
    fun add(context: Context, uri: Uri): String {
        root = context.applicationContext.filesDir
        val raw = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
            ?.let { JavaFiles.safeName(it, 120) } ?: "music.mp3"
        val name = if (raw.substringAfterLast('.', "").lowercase() in extensions) raw else "$raw.mp3"
        var out = File(songs, name)
        var n = 2
        while (out.exists()) out = File(songs, "${name.substringBeforeLast('.')} (${n++}).${name.substringAfterLast('.')}")
        val temp = File(songs, ".${out.name}.part")
        try {
            context.contentResolver.openInputStream(uri)?.use { input -> temp.outputStream().use { input.copyTo(it) } } ?: throw IOException(name)
            if (!temp.renameTo(out)) throw IOException(name)
        } finally {
            temp.delete()
        }
        val about = describe(out)
        change { it.objectOf("tracks").put(out.name, about) }
        return about.optString("title").ifEmpty { out.nameWithoutExtension }
    }

    fun delete(track: Track) {
        track.file.delete()
        track.cover?.delete()
        LyricsFinder.forget(track)
        change { o ->
            o.objectOf("tracks").remove(track.id)
            o.put(FAVORITES, JSONArray(o.optJSONArray(FAVORITES).strings() - track.id))
            lists(o) { list -> list.put("tracks", JSONArray(list.optJSONArray("tracks").strings() - track.id)) }
        }
    }

    fun rename(track: Track, title: String, artist: String) = change { it.objectOf("tracks").objectOf(track.id).put("title", title.trim()).put("artist", artist.trim()) }

    /** Gives [track] the picture at [uri]. */
    fun cover(context: Context, track: Track, uri: Uri) {
        val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: throw IOException(track.title)
        val name = keep(Pictures.decode(bytes, COVER) ?: throw IOException(track.title))
        change { it.objectOf("tracks").objectOf(track.id).put("cover", name) }
        track.cover?.delete()
    }

    fun favorite(track: Track, on: Boolean) = change { o ->
        val others = o.optJSONArray(FAVORITES).strings() - track.id
        o.put(FAVORITES, JSONArray(if (on) others + track.id else others))
    }

    private fun lists(o: JSONObject, what: (JSONObject) -> Unit) {
        val all = o.optJSONArray("playlists") ?: return
        for (i in 0 until all.length()) what(all.getJSONObject(i))
    }

    /** Makes a playlist and gives its id. */
    fun create(name: String, tracks: List<String> = emptyList()): String {
        val id = java.util.UUID.randomUUID().toString().take(8)
        change { o ->
            val all = o.optJSONArray("playlists") ?: JSONArray().also { o.put("playlists", it) }
            all.put(JSONObject().put("id", id).put("name", name.trim()).put("tracks", JSONArray(tracks)))
        }
        return id
    }

    /** Changes the name or the songs of a playlist, in the order they are given. */
    fun update(list: Playlist) = if (list.id == FAVORITES) change { it.put(FAVORITES, JSONArray(list.tracks)) } else change { o -> lists(o) { if (it.getString("id") == list.id) it.put("name", list.name).put("tracks", JSONArray(list.tracks)) } }

    fun remove(list: Playlist) = change { o ->
        val all = o.optJSONArray("playlists") ?: return@change
        o.put("playlists", JSONArray((0 until all.length()).map(all::getJSONObject).filter { it.getString("id") != list.id }))
    }

    /** The songs of [source]: a playlist's id, [FAVORITES], or empty for all of them. */
    fun of(source: String): List<Track> {
        if (source.isEmpty()) return tracks
        val ids = if (source == FAVORITES) favorites else playlists.firstOrNull { it.id == source }?.tracks ?: return tracks
        val byId = tracks.associateBy { it.id }
        return ids.mapNotNull(byId::get)
    }

    /** What was playing, for the game to go on with what the launcher played, and the other way round. */
    var now: JSONObject
        get() = runCatching { JSONObject(File(own, "now.json").readText()) }.getOrDefault(JSONObject())
        set(value) {
            runCatching { File(own, "now.json").writeText(value.toString()) }
        }
}
