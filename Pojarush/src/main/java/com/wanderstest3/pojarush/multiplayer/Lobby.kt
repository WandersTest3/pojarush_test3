package com.wanderstest3.pojarush.multiplayer

import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import kotlin.concurrent.thread

/** Somebody of the lobby, as the others see them. [id] is a hash of their launcher's ID, never the ID. */
data class Member(
    val id: String,
    val name: String,
    /** `pojarush`, `cryogenic`, `cryogenic_pc`, or empty for a launcher that didn't say. */
    val launcher: String = "",
    val slim: Boolean = false,
    /** How they come into the lobby (Openings). */
    val opening: String = "",
    /** The hashes of their pictures, or empty. */
    val skin: String = "",
    val cape: String = "",
    val host: Boolean = false,
    /** Whether a game is open there. */
    val playing: Boolean = false,
) {
    fun json(): JSONObject = JSONObject().put("id", id).put("name", name).put("launcher", launcher).put("slim", slim).put("opening", opening)
        .put("skin", skin).put("cape", cape).put("host", host).put("playing", playing)

    companion object {
        private val NAME = Regex("[A-Za-z0-9_]{1,16}")
        private val ID = Regex("[0-9a-f]{16,64}|name:[a-z0-9_]{1,16}")
        private val HASH = Regex("[0-9a-f]{40}")
        private val LAUNCHERS = setOf("pojarush", "cryogenic", "cryogenic_pc")

        fun of(json: JSONObject): Member? {
            val name = json.optString("name").takeIf(NAME::matches) ?: return null
            val id = json.optString("id").takeIf(ID::matches) ?: return null
            return Member(
                id, name, json.optString("launcher").takeIf { it in LAUNCHERS }.orEmpty(), json.optBoolean("slim"), json.optString("opening").take(16),
                json.optString("skin").takeIf(HASH::matches).orEmpty(), json.optString("cape").takeIf(HASH::matches).orEmpty(), json.optBoolean("host"), json.optBoolean("playing"),
            )
        }
    }
}

/** The world of who made the lobby: whether their friends can join it now, and what opened it. */
data class World(val open: Boolean = false, val game: String = "") {
    fun json(): JSONObject = JSONObject().put("open", open).put("game", game)

    companion object {
        fun of(json: JSONObject?) = World(json?.optBoolean("open") == true, json?.optString("game").orEmpty().take(40))
    }
}

/** The skins and capes of the lobby, each by the hash of its file. */
interface Textures {
    fun get(hash: String): ByteArray?
    fun put(hash: String, png: ByteArray)

    companion object {
        const val LIMIT = 96 * 1024

        fun hash(png: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(png).joinToString("") { "%02x".format(it) }.take(40)

        /** Whether [png] is a picture a skin or a cape can be: nothing else of a stranger's is kept. */
        fun valid(png: ByteArray): Boolean {
            val signature = intArrayOf(0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
            if (png.size !in 32..LIMIT || signature.indices.any { png[it].toInt() and 0xFF != signature[it] }) return false
            fun number(at: Int) = (0 until 4).fold(0) { all, i -> (all shl 8) or (png[at + i].toInt() and 0xFF) }
            val width = number(16)
            val height = number(20)
            return width in listOf(64, 128, 256, 512) && (height == width || height * 2 == width)
        }
    }
}

/** What the players of a lobby say to each other, through the room's own connection (docs/friends.md): [GREETING], and then
 * JSON, one in each line. */
internal class Wire(private val socket: Socket, input: InputStream? = null) : Closeable {
    private val from = input ?: BufferedInputStream(socket.getInputStream())
    private val to: OutputStream = socket.getOutputStream()

    init {
        socket.tcpNoDelay = true
        socket.soTimeout = SILENCE
    }

    fun greet() = synchronized(to) {
        to.write(GREETING)
        to.flush()
    }

    fun say(json: JSONObject) {
        val line = (json.toString() + "\n").toByteArray()
        synchronized(to) {
            to.write(line)
            to.flush()
        }
    }

    /** The next thing said, or null when there is nobody any more. */
    fun hear(): JSONObject? {
        val line = ByteArrayOutputStream()
        while (true) {
            val byte = from.read()
            if (byte < 0) return null
            if (byte == '\n'.code) break
            line.write(byte)
            if (line.size() > LINE) throw IOException("Too long")
        }
        return JSONObject(line.toString("UTF-8"))
    }

    override fun close() {
        runCatching { socket.close() }
    }

    companion object {
        val GREETING = "POJARUSH-LOBBY/1\n".toByteArray()
        const val BEAT = 5_000L
        private const val SILENCE = 20_000
        private const val LINE = 300 * 1024

        fun picture(hash: String, png: ByteArray): JSONObject = JSONObject().put("texture", hash).put("png", Base64.getEncoder().encodeToString(png))

        /** Keeps the picture that [json] brings. */
        fun keep(json: JSONObject, textures: Textures) {
            val hash = json.optString("texture").ifEmpty { return }
            val png = runCatching { Base64.getDecoder().decode(json.optString("png")) }.getOrNull() ?: return
            if (Textures.valid(png) && Textures.hash(png) == hash) textures.put(hash, png)
        }
    }
}

/** The lobby of who made the room. Everybody else's launcher is one of its [guests]. */
class LobbyHost(me: Member, private val textures: Textures, private val changed: () -> Unit) : Closeable {
    private class Guest(val wire: Wire, val order: Int) {
        @Volatile var member: Member? = null
        val sent = HashSet<String>()
    }

    private val guests = ConcurrentHashMap<Wire, Guest>()
    /** Those who came into the room with a launcher that has no lobby, by what the room says of them. */
    @Volatile private var others: List<Member> = emptyList()
    @Volatile private var me = me.copy(host = true)
    @Volatile private var next = 0
    @Volatile var world = World()
        private set

    val members: List<Member>
        get() {
            val here = guests.values.sortedBy { it.order }.mapNotNull { it.member }.distinctBy { it.id }
            val names = here.mapTo(HashSet()) { it.name.lowercase() } + me.name.lowercase()
            return (listOf(me) + here + others.filter { it.name.lowercase() !in names }).take(MOST)
        }

    fun me(member: Member) {
        me = member.copy(host = true)
        tell()
    }

    fun others(found: List<Member>) {
        if (found == others) return
        others = found
        tell()
    }

    fun world(now: World) {
        if (now == world) return
        world = now
        tell()
    }

    /** Stays with [socket], whose greeting was read, until it ends. */
    internal fun welcome(socket: Socket, input: InputStream) {
        if (guests.size >= MOST) return socket.close()
        val wire = Wire(socket, input)
        val guest = Guest(wire, synchronized(this) { next++ })
        guests[wire] = guest
        val beat = thread(name = "lobby-beat", isDaemon = true) {
            runCatching {
                while (guests.containsKey(wire)) {
                    Thread.sleep(Wire.BEAT)
                    wire.say(JSONObject())
                }
            }
        }
        try {
            wire.greet()
            while (true) {
                val said = wire.hear() ?: break
                Wire.keep(said, textures)
                val member = said.optJSONObject("me")?.let(Member::of) ?: continue
                // The pictures come before who wears them.
                guest.member = member.copy(host = false, skin = member.skin.takeIf { textures.get(it) != null }.orEmpty(), cape = member.cape.takeIf { textures.get(it) != null }.orEmpty())
                tell()
            }
        } catch (_: Exception) {
        } finally {
            guests.remove(wire)
            wire.close()
            beat.interrupt()
            tell()
        }
    }

    private fun tell() {
        changed()
        val members = members
        val news = JSONObject().put("members", JSONArray().apply { members.forEach { put(it.json()) } }).put("world", world.json())
        for (guest in guests.values) {
            if (guest.member == null) continue
            runCatching {
                synchronized(guest) {
                    for (hash in members.flatMap { listOf(it.skin, it.cape) }) if (hash.isNotEmpty() && hash !in guest.sent) {
                        guest.wire.say(Wire.picture(hash, textures.get(hash) ?: continue))
                        guest.sent += hash
                    }
                    guest.wire.say(news)
                }
            }.onFailure { guest.wire.close() }
        }
    }

    override fun close() {
        guests.keys.forEach { it.close() }
    }

    private companion object {
        const val MOST = 16
    }
}

/** The lobby of somebody else's room, which answers at [port] of this device. */
class LobbyGuest(private val port: Int, me: Member, private val textures: Textures, private val changed: () -> Unit) : Closeable {
    @Volatile private var me = me
    @Volatile private var wire: Wire? = null
    @Volatile private var over = false
    @Volatile var members: List<Member> = emptyList()
        private set
    @Volatile var world = World()
        private set
    /** Whether who made the room has a lobby: null until it answers. */
    @Volatile var there: Boolean? = null
        private set

    private val worker = thread(name = "lobby-guest", isDaemon = true) {
        var silent = 0
        while (!over) {
            val answered = runCatching { visit() }.getOrDefault(false)
            if (over) break
            silent = if (answered) 0 else silent + 1
            if (silent == 3 && there == null) {
                there = false
                changed()
            }
            runCatching { Thread.sleep(if (answered) 1_000 else 3_000) }
        }
    }

    fun me(member: Member) {
        me = member
        wire?.let { thread(isDaemon = true) { runCatching { introduce(it) } } }
    }

    /** Until the connection ends. Whether there was a lobby at all. */
    private fun visit(): Boolean {
        val socket = Socket()
        socket.connect(InetSocketAddress("127.0.0.1", port), 8_000)
        val input = BufferedInputStream(socket.getInputStream())
        val wire = Wire(socket, input)
        try {
            wire.greet()
            val greeting = ByteArray(Wire.GREETING.size)
            var read = 0
            while (read < greeting.size) read += input.read(greeting, read, greeting.size - read).also { if (it < 0) return false }
            if (!greeting.contentEquals(Wire.GREETING)) return false
            this.wire = wire
            there = true
            introduce(wire)
            val beat = thread(name = "lobby-beat", isDaemon = true) {
                runCatching {
                    while (this.wire === wire) {
                        Thread.sleep(Wire.BEAT)
                        wire.say(JSONObject())
                    }
                }
            }
            try {
                while (!over) {
                    val said = wire.hear() ?: break
                    Wire.keep(said, textures)
                    val list = said.optJSONArray("members") ?: continue
                    members = (0 until list.length()).mapNotNull { i -> list.optJSONObject(i)?.let(Member::of) }
                    world = World.of(said.optJSONObject("world"))
                    changed()
                }
            } catch (_: IOException) {
            } finally {
                beat.interrupt()
            }
            return true
        } finally {
            this.wire = null
            wire.close()
        }
    }

    private fun introduce(wire: Wire) = synchronized(wire) {
        val now = me
        for (hash in listOf(now.skin, now.cape)) if (hash.isNotEmpty()) textures.get(hash)?.let { wire.say(Wire.picture(hash, it)) }
        wire.say(JSONObject().put("me", now.json()))
    }

    override fun close() {
        over = true
        wire?.close()
        worker.interrupt()
    }
}
