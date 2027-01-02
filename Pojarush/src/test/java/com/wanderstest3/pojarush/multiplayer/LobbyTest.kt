package com.wanderstest3.pojarush.multiplayer

import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.DataInputStream
import java.io.File
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import javax.imageio.ImageIO
import kotlin.concurrent.thread

class LobbyTest {
    private class Kept : Textures {
        val all: MutableMap<String, ByteArray> = ConcurrentHashMap()
        override fun get(hash: String) = all[hash]
        override fun put(hash: String, png: ByteArray) {
            all[hash] = png
        }
    }

    private val open = ArrayList<Closeable>()
    private val here = InetAddress.getByName("127.0.0.1")

    @After fun close() = open.forEach { runCatching { it.close() } }

    private fun skin(color: Int): ByteArray = ByteArrayOutputStream().also { out ->
        ImageIO.write(BufferedImage(64, 64, BufferedImage.TYPE_INT_ARGB).apply { for (i in 0 until 64) setRGB(i, i, color) }, "png", out)
    }.toByteArray()

    private fun Kept.skin(color: Int): String = this@LobbyTest.skin(color).let { png -> Textures.hash(png).also { put(it, png) } }

    private fun id(letter: Char) = letter.toString().repeat(32)

    private fun until(what: String, seconds: Int = 10, check: () -> Boolean) {
        val end = System.currentTimeMillis() + seconds * 1000
        while (!check()) {
            assertTrue(what, System.currentTimeMillis() < end)
            Thread.sleep(20)
        }
    }

    private fun door(textures: Kept = Kept()): Pair<LobbyHost, Door> {
        val host = LobbyHost(Member(id('a'), "Wanders_Test3", "pojarush", opening = "mlg", skin = textures.skin(-1)), textures) {}
        return host to Door(host) { "No world yet" }.also(open::add)
    }

    @Test fun everybodySeesEverybody() {
        val atHost = Kept()
        val (host, door) = door(atHost)
        val atFirst = Kept()
        val atSecond = Kept()
        val first = LobbyGuest(door.port, Member(id('b'), "Steve", "pojarush", slim = true, opening = "cave", skin = atFirst.skin(0xFFFF0000.toInt()), cape = atFirst.skin(0xFF00FF00.toInt())), atFirst) {}.also(open::add)
        until("the first one came") { host.members.size == 2 }
        val second = LobbyGuest(door.port, Member(id('c'), "Alex", "cryogenic", skin = atSecond.skin(0xFF0000FF.toInt())), atSecond) {}.also(open::add)
        until("all see all") { first.members.size == 3 && second.members.size == 3 }
        assertEquals(listOf("Wanders_Test3", "Steve", "Alex"), second.members.map { it.name })
        assertEquals(listOf(true, false, false), second.members.map { it.host })
        assertEquals(listOf("mlg", "cave", ""), second.members.map { it.opening })
        assertEquals("cryogenic", first.members[2].launcher)
        for (at in listOf(atHost, atFirst, atSecond)) for (one in host.members) assertTrue(one.name, one.skin in at.all)
        assertTrue(host.members[1].cape in atSecond.all)

        host.world(World(true, "Rust 26.4.1"))
        until("the world is known") { first.world.open && second.world.game == "Rust 26.4.1" }
        first.me(Member(id('b'), "Steve", "pojarush", playing = true))
        until("what changes is known") { second.members.any { it.name == "Steve" && it.playing && it.skin.isEmpty() } }
        second.close()
        until("who leaves is gone") { first.members.map { it.name } == listOf("Wanders_Test3", "Steve") }
        host.others(listOf(Member("name:steve", "Steve"), Member("name:notch", "Notch")))
        until("nobody is there twice") { first.members.map { it.name } == listOf("Wanders_Test3", "Steve", "Notch") }
    }

    @Test fun aRoomWithoutALobbyIsNoticed() {
        val server = ServerSocket(0, 5, here).also(open::add)
        thread(isDaemon = true) { runCatching { while (true) server.accept().close() } }
        val guest = LobbyGuest(server.localPort, Member(id('b'), "Steve"), Kept()) {}.also(open::add)
        until("there is no lobby", 20) { guest.there == false }
    }

    @Test fun minecraftGoesThroughToTheWorld() {
        val (_, door) = door()
        val world = ServerSocket(0, 5, here).also(open::add)
        thread(isDaemon = true) {
            runCatching {
                while (true) world.accept().let { socket ->
                    thread(isDaemon = true) { socket.use { s -> runCatching { val buffer = ByteArray(1024); while (true) { val n = s.getInputStream().read(buffer); if (n < 0) break; s.getOutputStream().write(buffer, 0, n) } } } }
                }
            }
        }
        door.world = world.localPort
        // The second one begins as the lobby's greeting does.
        for (first in listOf(0x10, 'P'.code)) Socket(here, door.port).use { socket ->
            socket.soTimeout = 5_000
            val said = byteArrayOf(first.toByte(), 0, 1, 2, 3)
            socket.getOutputStream().write(said)
            val heard = ByteArray(5)
            DataInputStream(socket.getInputStream()).readFully(heard)
            assertEquals(said.toList(), heard.toList())
        }
    }

    @Test fun voicesGoThroughToo() {
        val (_, door) = door()
        val voice = DatagramSocket(0, here).also(open::add)
        door.world = voice.localPort
        thread(isDaemon = true) { runCatching { val p = DatagramPacket(ByteArray(64), 64); voice.receive(p); voice.send(DatagramPacket(p.data.copyOf(p.length).reversedArray(), p.length, p.socketAddress)) } }
        DatagramSocket().use { player ->
            player.soTimeout = 5_000
            player.send(DatagramPacket(byteArrayOf(1, 2, 3), 3, here, door.port))
            val back = DatagramPacket(ByteArray(64), 64)
            player.receive(back)
            assertEquals(listOf<Byte>(3, 2, 1), back.data.take(back.length))
        }
    }

    @Test fun withoutAWorldTheDoorAnswersByItself() {
        val (_, door) = door()
        Socket(here, door.port).use { socket ->
            socket.soTimeout = 5_000
            socket.getOutputStream().write(0xFE)
            assertEquals(0xFF, socket.getInputStream().read())
        }
        fun packet(vararg bytes: Byte) = byteArrayOf(bytes.size.toByte()) + bytes
        fun hello(next: Byte) = packet(0, 4, 9, *"127.0.0.1".toByteArray(), 0x63, 0xDD.toByte(), next)
        fun text(input: DataInputStream): String {
            fun number(): Int {
                var value = 0
                var shift = 0
                while (true) {
                    val b = input.readUnsignedByte()
                    value = value or ((b and 127) shl shift)
                    shift += 7
                    if (b and 128 == 0) return value
                }
            }
            number()
            assertEquals(0, number())
            return ByteArray(number()).also(input::readFully).decodeToString()
        }
        Socket(here, door.port).use { socket ->
            socket.soTimeout = 5_000
            val input = DataInputStream(socket.getInputStream())
            socket.getOutputStream().write(hello(1) + packet(0))
            assertEquals("No world yet", JSONObject(text(input)).getJSONObject("description").getString("text"))
            socket.getOutputStream().write(packet(1, 1, 2, 3, 4, 5, 6, 7, 8))
            assertEquals(listOf<Byte>(9, 1, 1, 2, 3, 4, 5, 6, 7, 8), ByteArray(10).also(input::readFully).toList())
        }
        Socket(here, door.port).use { socket ->
            socket.soTimeout = 5_000
            socket.getOutputStream().write(hello(2))
            assertEquals("No world yet", JSONObject(text(DataInputStream(socket.getInputStream()))).getString("text"))
        }
    }

    @Test fun strangersSayOnlyWhatIsAllowed() {
        assertNull(Member.of(JSONObject().put("id", id('a')).put("name", "<script>")))
        assertNull(Member.of(JSONObject().put("id", "../../x").put("name", "Steve")))
        val odd = Member.of(JSONObject().put("id", id('a')).put("name", "Steve").put("launcher", "other").put("skin", "../../etc/passwd"))!!
        assertEquals("", odd.launcher + odd.skin)
        assertTrue(Textures.valid(skin(1)))
        assertFalse(Textures.valid(ByteArray(200)))
        assertFalse(Textures.valid(skin(1).also { it[19] = 65 }))
        val kept = Kept()
        Wire.keep(Wire.picture("0".repeat(40), skin(1)), kept)
        assertTrue(kept.all.isEmpty())
    }

    @Test fun thePortComesFromTheLog() {
        val log = File.createTempFile("game", ".log")
        try {
            val port = WorldPort(log)
            assertEquals(0, port.look())
            log.appendText("[12:00:00] [Server thread/INFO]: Published LAN server on port 512")
            assertEquals(0, port.look())
            log.appendText("34\nmore\n")
            assertEquals(51234, port.look())
            log.appendText("[CHAT] Local game hosted on port [40001]\n")
            assertEquals(40001, port.look())
            log.appendText("nothing\n")
            assertEquals(40001, port.look())
            log.writeText("a new game\n")
            assertEquals(0, port.look())
            log.appendText("Started serving on 25565\n")
            assertEquals(25565, port.look())
        } finally {
            log.delete()
        }
    }
}
