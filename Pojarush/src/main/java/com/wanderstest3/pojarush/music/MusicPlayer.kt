package com.wanderstest3.pojarush.music

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.wanderstest3.pojarush.PojarushApp
import com.wanderstest3.pojarush.controls.ControlSettings
import org.json.JSONObject

enum class Repeat { OFF, ALL, ONE }

/** The music player of this process: the launcher's, or the open game's. Used from the main thread. */
class MusicPlayer private constructor(context: Context) {
    val app: Context = context.applicationContext
    private val settings = ControlSettings(app)
    private val main = Handler(Looper.getMainLooper())
    private var playback: Playback? = null
    /** The launcher or the game is on the screen. */
    private var here = false
    /** What the player pressed, or null until then: whether it plays by itself is a setting. */
    private var asked: Boolean? = null
    private var order: List<String> = emptyList()
    private var resumeAt = 0L
    /** What this process last kept of what was playing: when it isn't there any more, the other one played since. */
    private var kept = ""
    /** Songs in a row that didn't play. */
    private var failures = 0

    var track by mutableStateOf<Track?>(null)
        private set
    /** It plays, or would if this was on the screen. */
    var playing by mutableStateOf(false)
        private set
    /** Where the song comes from, as [MusicLibrary.of] takes it. */
    var source by mutableStateOf("")
        private set
    var repeat by mutableStateOf(Repeat.entries.firstOrNull { it.name == settings.musicRepeat } ?: Repeat.ALL)
        private set
    var shuffle by mutableStateOf(settings.musicShuffle)
        private set

    val position: Long get() = playback?.position ?: resumeAt
    private val byItself: Boolean get() = if (PojarushApp.inGame) settings.gameMusic else settings.musicInMenu

    var volume: Float
        get() = if (PojarushApp.inGame) settings.gameMusicVolume else settings.menuMusicVolume
        set(value) {
            if (PojarushApp.inGame) settings.gameMusicVolume = value else settings.menuMusicVolume = value
            playback?.volume = value
        }

    /** The launcher or the game came to the screen, or left it. */
    fun show(on: Boolean) {
        if (here == on) return
        here = on
        if (on) {
            if (MusicLibrary.now.toString() != kept || track == null) recall()
            refresh()
        } else {
            remember()
            playback?.hold(true)
        }
    }

    private fun recall() {
        close()
        val now = MusicLibrary.now
        source = now.optString("source")
        resumeAt = now.optLong("position")
        track = MusicLibrary.tracks.firstOrNull { it.id == now.optString("track") }
        if (track == null) resumeAt = 0
    }

    private fun remember() {
        val one = track ?: return
        val now = JSONObject().put("track", one.id).put("position", position).put("source", source)
        MusicLibrary.now = now
        kept = now.toString()
    }

    /** Looks again at the settings and the library. */
    fun refresh() {
        val songs = MusicLibrary.tracks
        if (track != null && songs.none { it.id == track!!.id }) {
            close()
            track = null
            resumeAt = 0
        } else track = songs.firstOrNull { it.id == track?.id }
        if (order.toSet() != MusicLibrary.of(source).mapTo(HashSet()) { it.id }) order = emptyList()
        playing = songs.isNotEmpty() && (asked ?: byItself)
        if (!playing || !here) {
            playback?.hold(true)
            return
        }
        if (track == null) return step(1)
        val now = playback
        if (now == null) begin(track!!, resumeAt) else {
            now.volume = volume
            now.hold(false)
        }
    }

    private fun begin(one: Track, from: Long = 0L) {
        close()
        track = one
        resumeAt = from
        lateinit var made: Playback
        made = Playback(one.file, from) { failed -> main.post { if (playback === made) ended(failed) } }
        playback = made
        made.volume = volume
        applyEffects()
        if (!playing || !here) made.hold(true)
        made.start()
        remember()
    }

    private fun close() {
        playback?.close()
        playback = null
    }

    private fun ended(failed: Boolean) {
        close()
        resumeAt = 0
        failures = if (failed) failures + 1 else 0
        if (failures > order.size.coerceAtMost(20)) {
            asked = false
            playing = false
            return
        }
        if (repeat == Repeat.ONE && !failed) return begin(track ?: return)
        if (repeat == Repeat.OFF && songs().lastOrNull() == track?.id) {
            asked = false
            playing = false
            return
        }
        step(1)
    }

    /** The songs of the source in the order they play. */
    private fun songs(): List<String> {
        if (order.isEmpty()) {
            val all = MusicLibrary.of(source).map { it.id }
            order = if (shuffle) listOfNotNull(track?.id?.takeIf { it in all }).let { first -> first + (all - first.toSet()).shuffled() } else all
        }
        return order
    }

    private fun step(by: Int) {
        val songs = songs()
        if (songs.isEmpty()) {
            if (source.isEmpty()) return
            source = ""
            return step(by)
        }
        val at = songs.indexOf(track?.id)
        val next = MusicLibrary.tracks.firstOrNull { it.id == songs[if (at < 0) 0 else (at + by).mod(songs.size)] } ?: return
        begin(next)
    }

    /** Plays [one] now, and what comes after it in [from]. */
    fun play(one: Track, from: String = "") {
        if (from != source) {
            source = from
            order = emptyList()
        }
        if (shuffle) order = emptyList()
        asked = true
        playing = true
        failures = 0
        track = one
        begin(one)
    }

    /** Plays all of [from], from its first song or a random one. */
    fun playAll(from: String) = MusicLibrary.of(from).let { all -> (if (shuffle) all.randomOrNull() else all.firstOrNull())?.let { play(it, from) } }

    fun toggle() {
        asked = !playing
        if (!playing) failures = 0
        refresh()
        remember()
    }

    fun next() = step(1)

    /** Back to the start of the song, or to the one before when it only began. */
    fun previous() = if (position > 4000) seek(0) else step(-1)

    fun seek(to: Long) {
        resumeAt = to
        playback?.seek(to)
    }

    fun changeRepeat() {
        repeat = Repeat.entries[(repeat.ordinal + 1) % Repeat.entries.size]
        settings.musicRepeat = repeat.name
    }

    fun changeShuffle() {
        shuffle = !shuffle
        settings.musicShuffle = shuffle
        order = emptyList()
    }

    fun applyEffects() {
        playback?.muffle = if (settings.musicMuffled) settings.musicMuffle else 0f
        playback?.bass = if (settings.musicBassOn) settings.musicBass else 0f
    }

    fun release() {
        here = false
        remember()
        close()
    }

    companion object {
        private var made: MusicPlayer? = null

        fun of(context: Context): MusicPlayer = made ?: MusicPlayer(context).also { made = it }
    }
}
