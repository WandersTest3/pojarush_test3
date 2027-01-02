package com.wanderstest3.pojarush.multiplayer

import java.io.File
import java.io.RandomAccessFile
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket

/** The port of the world a game opened to the LAN, which every one of them writes to its log. */
internal class WorldPort(private val log: File) {
    private var at = 0L
    private var rest = ""
    private var said = 0

    /** The port the game last said, whether or not the world is still open, or 0. */
    fun look(): Int {
        val length = log.length()
        if (length < at) {
            // Another game began, with a log of its own.
            at = 0
            rest = ""
            said = 0
        }
        if (length > at) runCatching {
            RandomAccessFile(log, "r").use { file ->
                val from = maxOf(at, length - MOST)
                file.seek(from)
                val bytes = ByteArray((length - from).toInt())
                file.readFully(bytes)
                at = length
                val text = rest + String(bytes, Charsets.ISO_8859_1)
                val end = text.lastIndexOf('\n') + 1
                SAID.findAll(text.substring(0, end)).lastOrNull()?.let { said = it.groupValues[1].toInt() }
                rest = text.substring(end).takeLast(400)
            }
        }
        return said
    }

    companion object {
        private const val MOST = 8L * 1024 * 1024
        /** Minecraft Java's words for it, and Horizon's. */
        private val SAID = Regex("(?:Started serving on|Started on|hosted on port|Published LAN server on port) \\[?(\\d{2,5})\\b")

        fun answers(port: Int): Boolean = port in 1..65535 && runCatching { Socket().use { it.connect(InetSocketAddress(InetAddress.getByName("127.0.0.1"), port), 1_500) } }.isSuccess
    }
}
