package com.wanderstest3.pojarush.multiplayer

import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.InputStream
import java.io.OutputStream
import java.io.PushbackInputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketAddress
import java.util.concurrent.ConcurrentHashMap
import kotlin.concurrent.thread

/** What the room has for a Minecraft world: a port of this device's own that is there as long as the room, whatever world is
 * open. It lets Minecraft through to the world's own port ([world]), or says there is none yet, and takes the launchers to
 * the [lobby]. */
class Door(private val lobby: LobbyHost, private val waiting: () -> String) : Closeable {
    private val here: InetAddress = InetAddress.getByName("127.0.0.1")
    private val server = ServerSocket(0, 50, here)
    private val talk = DatagramSocket(InetSocketAddress(here, server.localPort))
    private val talkers = ConcurrentHashMap<SocketAddress, DatagramSocket>()
    val port: Int get() = server.localPort

    /** The port of the world that is open, or 0. */
    @Volatile var world = 0

    init {
        thread(name = "door", isDaemon = true) {
            while (!server.isClosed) {
                val socket = runCatching { server.accept() }.getOrNull() ?: continue
                thread(name = "door-guest", isDaemon = true) { socket.use { runCatching { enter(it) } } }
            }
        }
        thread(name = "door-talk", isDaemon = true) { runCatching { relay() } }
    }

    private fun enter(socket: Socket) {
        socket.tcpNoDelay = true
        socket.soTimeout = 20_000
        val input = PushbackInputStream(socket.getInputStream().buffered(), Wire.GREETING.size)
        val first = input.read()
        // The way servers were asked before 1.7, as Terracotta does to know that there still is one.
        if (first == 0xFE) return socket.getOutputStream().run {
            val text = "§1\u0000127\u0000Pojarush\u0000Pojarush\u00000\u00000"
            write(byteArrayOf(0xFF.toByte(), 0, text.length.toByte()) + text.toByteArray(Charsets.UTF_16BE))
            flush()
        }
        if (first < 0) return
        input.unread(first)
        if (first == Wire.GREETING[0].toInt()) {
            val start = ByteArray(Wire.GREETING.size)
            var read = 0
            while (read < start.size) {
                val more = input.read(start, read, start.size - read)
                if (more < 0) break
                read += more
                if ((0 until read).any { start[it] != Wire.GREETING[it] }) break
            }
            if (read == start.size && start.contentEquals(Wire.GREETING)) return lobby.welcome(socket, input)
            input.unread(start, 0, read)
        }
        val to = world
        if (to != 0) {
            val game = Socket()
            val through = runCatching { game.connect(InetSocketAddress(here, to), 4_000) }.isSuccess
            if (through) return game.use { join(socket, input, it) }
        }
        nobody(input, socket.getOutputStream())
    }

    private fun join(guest: Socket, input: InputStream, game: Socket) {
        guest.soTimeout = 0
        game.tcpNoDelay = true
        val back = thread(name = "door-back", isDaemon = true) {
            runCatching { pour(game.getInputStream(), guest.getOutputStream()) }
            runCatching { guest.close() }
            runCatching { game.close() }
        }
        runCatching {
            // What was read already goes first: asked for more than that, the stream would wait for it.
            val begun = ByteArray(input.available())
            game.getOutputStream().write(begun, 0, maxOf(0, input.read(begun)))
            pour(input, game.getOutputStream())
        }
        runCatching { game.close() }
        runCatching { guest.close() }
        back.join(2_000)
    }

    private fun pour(from: InputStream, to: OutputStream) {
        val buffer = ByteArray(32 * 1024)
        while (true) {
            val n = from.read(buffer)
            if (n < 0) return
            to.write(buffer, 0, n)
            to.flush()
        }
    }

    /** Tells a Minecraft that looks at the room's server, or wants into it, that no world is open yet. */
    private fun nobody(input: InputStream, output: OutputStream) {
        val hello = packet(input) ?: return
        if (hello.read() != 0) return
        number(hello)
        hello.skip(number(hello).toLong())
        hello.skip(2)
        val text = JSONObject().put("text", waiting())
        if (number(hello) != 1) return send(output, 0, text.toString().toByteArray())
        packet(input) ?: return
        val status = JSONObject()
            .put("version", JSONObject().put("name", "Pojarush").put("protocol", -1))
            .put("players", JSONObject().put("max", 16).put("online", lobby.members.size))
            .put("description", text)
        send(output, 0, status.toString().toByteArray())
        val ping = packet(input) ?: return
        ping.read()
        val time = ping.readBytes()
        output.write(byteArrayOf((time.size + 1).toByte(), 1) + time)
        output.flush()
    }

    private fun packet(input: InputStream): InputStream? {
        val length = runCatching { number(input) }.getOrDefault(0)
        if (length !in 1..4096) return null
        val bytes = ByteArray(length)
        var read = 0
        while (read < length) read += input.read(bytes, read, length - read).also { if (it < 0) return null }
        return bytes.inputStream()
    }

    private fun number(input: InputStream): Int {
        var value = 0
        for (i in 0 until 5) {
            val byte = input.read()
            if (byte < 0) throw java.io.EOFException()
            value = value or ((byte and 0x7F) shl (7 * i))
            if (byte and 0x80 == 0) return value
        }
        throw java.io.IOException("Number")
    }

    private fun number(value: Int): ByteArray {
        val out = ByteArrayOutputStream()
        var left = value
        while (left and 0x7F.inv() != 0) {
            out.write(left and 0x7F or 0x80)
            left = left ushr 7
        }
        out.write(left)
        return out.toByteArray()
    }

    private fun send(output: OutputStream, id: Int, text: ByteArray) {
        val body = number(id) + number(text.size) + text
        output.write(number(body.size) + body)
        output.flush()
    }

    /** What mods say beside the game's own connection, such as a voice chat on the world's port. */
    private fun relay() {
        val packet = DatagramPacket(ByteArray(64 * 1024), 64 * 1024)
        while (!talk.isClosed) {
            packet.length = packet.data.size
            talk.receive(packet)
            val to = world
            if (to == 0) continue
            val from = packet.socketAddress
            if (talkers.size > 64) talkers.values.toList().also { talkers.clear() }.forEach { it.close() }
            val out = talkers.getOrPut(from) { DatagramSocket().also { socket -> thread(name = "door-talk-back", isDaemon = true) { runCatching { answer(socket, from) }; talkers.remove(from, socket) } } }
            runCatching { out.send(DatagramPacket(packet.data, packet.length, here, to)) }
        }
    }

    private fun answer(socket: DatagramSocket, to: SocketAddress) = socket.use {
        socket.soTimeout = 120_000
        val packet = DatagramPacket(ByteArray(64 * 1024), 64 * 1024)
        while (!talk.isClosed) {
            packet.length = packet.data.size
            socket.receive(packet)
            talk.send(DatagramPacket(packet.data, packet.length, to))
        }
    }

    override fun close() {
        runCatching { server.close() }
        talk.close()
        talkers.values.forEach { it.close() }
        lobby.close()
    }
}
