package net.pl.peak

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.security.MessageDigest
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test

class VerifiedDownloadTest {
    private val data = "minecraft-download-test".toByteArray()
    private val digest = MessageDigest.getInstance("SHA-256").digest(data).joinToString("") { "%02x".format(it) }

    private fun temporary(body: (File) -> Unit) {
        val root = Files.createTempDirectory("peak-download").toFile()
        try { body(File(root, "game.jar")) } finally { root.deleteRecursively() }
    }

    private fun client(code: Int, bytes: ByteArray, range: String? = null, inspect: (okhttp3.Request) -> Unit = {}): OkHttpClient =
        OkHttpClient.Builder().addInterceptor { chain ->
            inspect(chain.request())
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(code).message("test").body(bytes.toResponseBody())
                .apply { if (range != null) header("Content-Range", range) }.build()
        }.build()

    private fun fetch(client: OkHttpClient, file: File, progress: (Long) -> Unit = {}) =
        VerifiedDownload.fetch(client, "https://example.com/game.jar", file, "SHA-256", digest,
            data.size.toLong(), attempts = 1, pause = {}, progress = progress)

    @Test fun resumesAtTheVerifiedRangeOffset() = temporary { file ->
        File(file.path + ".part").writeBytes(data.take(5).toByteArray())
        fetch(client(206, data.drop(5).toByteArray(), "bytes 5-${data.lastIndex}/${data.size}") {
            assertEquals("bytes=5-", it.header("Range"))
            assertEquals("identity", it.header("Accept-Encoding"))
        }, file)
        assertArrayEquals(data, file.readBytes())
    }

    @Test fun serverIgnoringRangeReplacesRatherThanAppends() = temporary { file ->
        File(file.path + ".part").writeText("old")
        val updates = mutableListOf<Long>()
        fetch(client(200, data), file) { updates += it }
        assertArrayEquals(data, file.readBytes())
        assertEquals(data.size.toLong(), updates.last())
    }

    @Test fun wrongRangeIsRejectedAndPartialIsReset() = temporary { file ->
        val part = File(file.path + ".part").apply { writeText("old") }
        assertThrows(IOException::class.java) { fetch(client(206, data, "bytes 9-30/31"), file) }
        assertFalse(file.exists())
        assertFalse(part.exists())
    }

    @Test fun checksumMismatchIsNeverInstalled() = temporary { file ->
        assertThrows(IOException::class.java) { fetch(client(200, ByteArray(data.size)), file) }
        assertFalse(file.exists())
        assertFalse(File(file.path + ".part").exists())
    }

    @Test fun incompleteTransferIsRetainedForRetry() = temporary { file ->
        assertThrows(IOException::class.java) { fetch(client(200, data.take(5).toByteArray()), file) }
        assertFalse(file.exists())
        assertEquals(5L, File(file.path + ".part").length())
    }

    @Test fun completedPartialDoesNotNeedAnotherNetworkRequest() = temporary { file ->
        File(file.path + ".part").writeBytes(data)
        fetch(client(500, byteArrayOf()) { fail("Network should not be used") }, file)
        assertArrayEquals(data, file.readBytes())
    }
}
