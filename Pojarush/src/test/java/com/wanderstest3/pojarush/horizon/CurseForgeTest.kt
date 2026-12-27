package com.wanderstest3.pojarush.horizon

import java.io.IOException
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class CurseForgeTest {
    private fun response(url: String = "https://edge.forgecdn.net/files/1/2/pack.zip", game: String = "26.3", name: String = "pack.zip", hashes: String = """[{"algo":1,"value":"${"a".repeat(40)}"}]""") = JSONObject("""
        {"data":[{"isAvailable":true,"fileName":"$name","downloadUrl":"$url",
          "fileLength":1024,"gameVersions":["$game"],"hashes":$hashes}]}
    """.trimIndent())

    @Test fun parsesSupportedPackSearchAndPagination() {
        val body = JSONObject("""{"data":[{"id":123,"name":"Example","slug":"example","summary":"A pack",
          "authors":[{"name":"Author"}],"downloadCount":42},{"id":0}],"pagination":{"totalCount":24000}}""")
        val page = CurseForge.parseSearch(body, PackKind.RESOURCE)
        assertEquals(10000, page.total)
        assertEquals(1, page.entries.size)
        assertEquals("123", page.entries.single().id)
        assertEquals("resourcepack", page.entries.single().kind)
        assertEquals(RegistryEntry.CURSEFORGE, page.entries.single().source)
        assertEquals("Author", page.entries.single().authors)
        assertEquals("shader", CurseForge.parseSearch(body, PackKind.SHADER).entries.single().kind)
    }

    @Test fun selectsCompatibleZipAndItsChecksum() {
        val file = CurseForge.selectFile(response(), "26.3")
        assertEquals("pack.zip", file.name)
        assertEquals(1024L, file.size)
        assertEquals("a".repeat(40), file.sha1)
    }

    @Test fun refusesIncompatibleVersionsAndUnavailableFiles() {
        assertThrows(IOException::class.java) { CurseForge.selectFile(response(game = "1.20"), "26.3") }
        val unavailable = response().apply { getJSONArray("data").getJSONObject(0).put("isAvailable", false) }
        assertThrows(IOException::class.java) { CurseForge.selectFile(unavailable, "26.3") }
    }

    @Test fun respectsDisabledDownloadsAndRejectsUntrustedLinks() {
        listOf("null", "http://edge.forgecdn.net/pack.zip", "https://example.com/pack.zip",
            "https://forgecdn.net.evil.example/pack.zip").forEach { url ->
            assertThrows(IOException::class.java) { CurseForge.selectFile(response(url = url), "26.3") }
        }
    }

    @Test fun rejectsUnsafeNamesAndMissingChecksums() {
        listOf("../pack.zip", ".hidden.zip", "mod.jar").forEach { name ->
            assertThrows(IOException::class.java) { CurseForge.selectFile(response(name = name), "26.3") }
        }
        assertThrows(IOException::class.java) { CurseForge.selectFile(response(hashes = "[]"), "26.3") }
    }

    @Test fun doesNotOfferJavaMods() {
        assertThrows(IllegalArgumentException::class.java) { CurseForge.parseSearch(JSONObject(), PackKind.MOD) }
        assertThrows(IOException::class.java) { CurseForge.site(PackKind.MOD) }
    }
}
