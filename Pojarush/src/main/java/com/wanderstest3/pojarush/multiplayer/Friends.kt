package com.wanderstest3.pojarush.multiplayer

import android.content.Context
import android.content.Intent
import android.os.Build
import com.wanderstest3.pojarush.KeepAliveService
import com.wanderstest3.pojarush.Paths
import com.wanderstest3.pojarush.Players
import com.wanderstest3.pojarush.Profile
import com.wanderstest3.pojarush.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** The lobby: a Terracotta room where friends are before, while and after they play, whatever process asks for it. The room
 * is in a process of its own ([FriendsService]), which writes what happens in it to a file that the others read. */
object Friends {
    enum class Kind { OFF, DOWNLOADING, OPENING, JOINING, HOSTING, JOINED, FAILED }

    data class State(
        val kind: Kind = Kind.OFF,
        val part: Float = 0f,
        val room: String = "",
        /** Where the friend's world is on this phone. */
        val address: String = "",
        val reason: String = "",
        val members: List<Member> = emptyList(),
        val world: World = World(),
    ) {
        /** There is a room, or there will be. */
        val on: Boolean get() = kind != Kind.OFF && kind != Kind.FAILED

        internal fun json(): JSONObject = JSONObject().put("kind", kind.name).put("part", part.toDouble()).put("room", room).put("address", address).put("reason", reason)
            .put("members", JSONArray().apply { members.forEach { put(it.json()) } }).put("world", world.json())

        internal companion object {
            fun of(json: JSONObject): State {
                val list = json.optJSONArray("members") ?: JSONArray()
                return State(
                    Kind.valueOf(json.getString("kind")), json.optDouble("part").toFloat(), json.optString("room"), json.optString("address"), json.optString("reason"),
                    (0 until list.length()).mapNotNull { Member.of(list.getJSONObject(it)) }, World.of(json.optJSONObject("world")),
                )
            }
        }
    }

    private val _state = MutableStateFlow(State())
    val state = _state.asStateFlow()

    internal val folder: File get() = File(Paths.cache, "friends")
    internal val said: File get() = File(folder, "state.json")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var reader: Job? = null

    /** The pictures of the lobby, which every process of the launcher reads. */
    val textures = object : Textures {
        private fun file(hash: String) = File(folder, "$hash.png")
        override fun get(hash: String): ByteArray? = file(hash).takeIf { it.isFile }?.readBytes()
        override fun put(hash: String, png: ByteArray) {
            if (file(hash).isFile) return
            folder.mkdirs()
            val part = File(folder, "$hash.${System.nanoTime()}.part")
            part.writeBytes(png)
            part.renameTo(file(hash))
        }
    }

    /** Whether there is a room now, as its process says every few seconds. */
    private fun alive(): Boolean = System.currentTimeMillis() - said.lastModified() in -5_000..QUIET

    /** Follows the room, if there is one. */
    @Synchronized
    fun look() {
        if (reader?.isActive == true || !alive()) return
        reader = scope.launch {
            var seen = ""
            while (alive()) {
                val text = runCatching { said.readText() }.getOrDefault(seen)
                if (text != seen) runCatching { _state.value = State.of(JSONObject(text)) }.onSuccess { seen = text }
                if (!_state.value.on) return@launch
                delay(400)
            }
            _state.value = State()
        }
    }

    /** Back to having no room, after one that [State.Kind.FAILED]. */
    fun forget() {
        if (!_state.value.on) _state.value = State()
    }

    private fun send(context: Context, what: JSONObject) {
        val app = context.applicationContext
        runCatching {
            val intent = Intent(app, FriendsService::class.java).putExtra(FriendsService.DO, what.toString())
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) app.startForegroundService(intent) else app.startService(intent)
        }.onFailure { _state.value = State(Kind.FAILED, reason = it.message ?: it.toString()) }
    }

    private fun begin(context: Context, kind: Kind, profile: Profile, what: JSONObject) {
        val app = context.applicationContext
        folder.mkdirs()
        _state.value = State(kind)
        scope.launch {
            runCatching {
                val card = Players.card(app, profile)
                _state.value = State(kind, members = listOf(card))
                said.writeText(_state.value.json().toString())
                send(app, what.put("me", card.json()))
                look()
            }.onFailure { _state.value = State(Kind.FAILED, reason = it.message ?: it.toString()) }
        }
    }

    /** Makes a room. [log] is where a game that is open already writes. */
    fun host(context: Context, profile: Profile, log: File? = null, game: String = "") = begin(context, Kind.OPENING, profile, game(JSONObject().put("do", "host"), log, game))

    fun join(context: Context, room: String, profile: Profile, log: File? = null, game: String = "") = begin(context, Kind.JOINING, profile, game(JSONObject().put("do", "join").put("room", room), log, game))

    private fun game(json: JSONObject, log: File?, game: String): JSONObject = if (log == null) json else json.put("log", log.path).put("game", game)

    /** How this player looks changed. */
    fun refresh(context: Context, profile: Profile) {
        if (!_state.value.on) return
        val app = context.applicationContext
        scope.launch { runCatching { send(app, JSONObject().put("do", "me").put("me", Players.card(app, profile).json())) } }
    }

    /** A game opens, which writes what it does to [log]: in the room it is known that this player is in it, and the world it opens to the LAN is the room's. */
    fun playing(context: Context, log: File, game: String) {
        if (alive()) send(context, game(JSONObject().put("do", "playing"), log, game))
    }

    fun stopped(context: Context) {
        if (alive()) send(context, JSONObject().put("do", "stopped"))
    }

    /** The port of a world that the launcher didn't find by itself. */
    fun world(context: Context, port: Int) = send(context, JSONObject().put("do", "world").put("port", port))

    fun leave(context: Context) {
        if (alive()) send(context, JSONObject().put("do", "leave"))
        _state.value = State()
    }

    /** Where a game that starts now goes: the friend's world, when it is open and of the same [version] of Minecraft. */
    fun destination(version: String): String? = _state.value.takeIf { it.kind == Kind.JOINED && it.world.open && it.address.isNotEmpty() && it.world.game.substringAfter(' ') == version }?.address

    private const val QUIET = 15_000L
}

/** The room itself: Terracotta, the door that its world is behind, and who is in it. */
class FriendsService : KeepAliveService() {
    override val notificationId = 3007
    override val title = R.string.lobby_title
    override val body = R.string.lobby_notification

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val orders = Channel<JSONObject>(Channel.UNLIMITED)
    private var me: Member? = null
    private var host: LobbyHost? = null
    private var guest: LobbyGuest? = null
    private var door: Door? = null
    private var log: WorldPort? = null
    private var game = ""
    @Volatile private var typed = 0
    /** What was found of those whose launcher has no lobby. */
    private val strangers = HashMap<String, Member>()

    override fun onCreate() {
        super.onCreate()
        scope.launch { for (order in orders) runCatching { obey(order) }.onFailure { android.util.Log.w("Pojarush", "Friends", it) } }
        scope.launch { Terracotta.state.collect { orders.send(JSONObject().put("do", "tell")) } }
        scope.launch {
            while (true) {
                delay(1_500)
                orders.send(JSONObject().put("do", "look"))
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val answer = super.onStartCommand(intent, flags, startId)
        val order = intent?.getStringExtra(DO)?.let { runCatching { JSONObject(it) }.getOrNull() }
        if (order == null) stopSelf() else orders.trySend(order)
        return answer
    }

    private fun obey(order: JSONObject) {
        order.optJSONObject("me")?.let(Member::of)?.let { me = it }
        val me = me
        order.optString("log").takeIf { it.isNotEmpty() }?.let {
            log = WorldPort(File(it))
            game = order.optString("game")
        }
        when (order.getString("do")) {
            "host" -> if (me != null) {
                clear()
                val lobby = LobbyHost(playing(me), Friends.textures) { orders.trySend(JSONObject().put("do", "tell")) }
                val entrance = Door(lobby) { getString(R.string.lobby_no_world, me.name) }
                host = lobby
                door = entrance
                Terracotta.host(this, me.name, entrance.port)
            }
            "join" -> if (me != null) {
                clear()
                Terracotta.join(this, order.getString("room"), me.name)
            }
            "me", "playing" -> introduce()
            "stopped" -> {
                log = null
                typed = 0
                introduce()
            }
            "world" -> typed = order.getInt("port")
            "leave" -> {
                clear()
                Terracotta.leave()
                Friends.said.delete()
                stopSelf()
                return
            }
            "look" -> if (host != null) world() else announce()
            "found" -> Member.of(order.getJSONObject("stranger"))?.let { strangers[it.name] = it }
        }
        tell()
    }

    private fun playing(me: Member) = me.copy(playing = log != null)

    private fun introduce() {
        val now = playing(me ?: return)
        host?.me(now)
        guest?.me(now)
    }

    private fun clear() {
        guest?.close()
        guest = null
        door?.close()
        door = null
        host = null
        typed = 0
        strangers.clear()
    }

    /** Whether there is a world to go to now. */
    private fun world() {
        val lobby = host ?: return
        val port = listOf(log?.look() ?: 0, typed).firstOrNull { it > 0 && WorldPort.answers(it) } ?: 0
        door?.world = port
        lobby.world(World(port > 0, if (port > 0) game else ""))
    }

    /** Tells the game of this phone about the friend's world, as the LAN would: off Wi-Fi, Terracotta's own word goes nowhere. */
    private fun announce() {
        val now = Terracotta.state.value as? Terracotta.State.Joined ?: return
        val lobby = guest ?: return
        if (lobby.there != false && !lobby.world.open) return
        val leader = lobby.members.firstOrNull { it.host }?.name ?: "Pojarush"
        val word = "[MOTD]$leader · Pojarush[/MOTD][AD]${now.address.substringAfter(':', "25565")}[/AD]".toByteArray()
        runCatching { java.net.DatagramSocket().use { it.send(java.net.DatagramPacket(word, word.size, java.net.InetAddress.getByName("127.0.0.1"), Terracotta.LAN)) } }
    }

    private fun tell() {
        val now = Terracotta.state.value
        if (now is Terracotta.State.Hosting) host?.others(now.players.drop(1).mapNotNull(::stranger))
        if (now is Terracotta.State.Joined && guest == null) me?.let { card ->
            guest = LobbyGuest(now.address.substringAfter(':', "25565").toInt(), playing(card), Friends.textures) { orders.trySend(JSONObject().put("do", "tell")) }
        }
        val alone = listOfNotNull(me?.let(::playing))
        val state = when (now) {
            Terracotta.State.Off -> if (me == null) return else Friends.State(Friends.Kind.OPENING, members = alone)
            is Terracotta.State.Downloading -> Friends.State(Friends.Kind.DOWNLOADING, now.part, members = alone)
            Terracotta.State.Opening -> Friends.State(Friends.Kind.OPENING, members = alone)
            Terracotta.State.Joining -> Friends.State(Friends.Kind.JOINING, members = alone)
            is Terracotta.State.Hosting -> Friends.State(Friends.Kind.HOSTING, room = now.room, members = host?.members ?: alone, world = host?.world ?: World())
            is Terracotta.State.Joined -> {
                val lobby = guest
                // A room of another launcher has no lobby, only a world that is always open.
                if (lobby?.there == false) Friends.State(Friends.Kind.JOINED, address = now.address, members = alone + now.players.filter { it != me?.name }.mapNotNull(::stranger), world = World(true))
                else Friends.State(Friends.Kind.JOINED, address = now.address, members = lobby?.members?.ifEmpty { alone } ?: alone, world = lobby?.world ?: World())
            }
            is Terracotta.State.Failed -> Friends.State(Friends.Kind.FAILED, reason = now.reason)
        }
        write(state)
        if (state.kind == Friends.Kind.FAILED) {
            clear()
            // Whoever reads it has the time to.
            scope.launch {
                delay(3_000)
                if (Terracotta.state.value is Terracotta.State.Failed) stopSelf()
            }
        }
    }

    private fun write(state: Friends.State) {
        val file = Friends.said
        val text = state.json().toString()
        if (text == written) {
            file.setLastModified(System.currentTimeMillis())
            return
        }
        val part = File(file.path + ".part")
        part.parentFile?.mkdirs()
        part.writeText(text)
        if (part.renameTo(file)) written = text
    }

    private var written = ""

    private fun stranger(name: String): Member? {
        strangers[name]?.let { return it }
        val bare = Member.of(JSONObject().put("id", "name:" + name.lowercase()).put("name", name)) ?: return null
        strangers[name] = bare
        scope.launch {
            val found = runCatching { Players.find(this@FriendsService, bare, Friends.textures) }.getOrNull() ?: return@launch
            orders.send(JSONObject().put("do", "found").put("stranger", found.json()))
        }
        return bare
    }

    override fun onDestroy() {
        clear()
        Terracotta.leave()
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        internal const val DO = "do"
    }
}
