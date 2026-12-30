package net.pl.peak.horizon

import java.io.IOException
import org.json.JSONObject
import org.junit.Assert.assertThrows
import org.junit.Test

class MinecraftLockTest {
    private fun lock(version: String = "26.3") = JSONObject().put("version", version)
        .put("client_sha1", "a".repeat(40))
        .put("server_sha1", "b".repeat(40))
        .put("accepted_asset_index_sha1", org.json.JSONArray().put("c".repeat(40)))

    private fun manifest() = JSONObject().put("downloads", JSONObject()
        .put("client", JSONObject().put("sha1", "a".repeat(40)))
        .put("server", JSONObject().put("sha1", "b".repeat(40))))
        .put("assetIndex", JSONObject().put("sha1", "c".repeat(40)))

    @Test fun matching26Point3LockAndVersionFileCanDownload() {
        MinecraftLock.requireVersion(lock(), "26.3")
        MinecraftLock.requireManifest(lock(), manifest())
    }

    @Test fun newerUpstreamBundleFailsBeforeMojangRequest() {
        assertThrows(IOException::class.java) { MinecraftLock.requireVersion(lock("26.4.1"), "26.3") }
    }

    @Test fun mixedManifestCannotInstallWrongJarOrAssetIndex() {
        for (type in listOf("client", "server")) {
            val changed = manifest()
            changed.getJSONObject("downloads").getJSONObject(type).put("sha1", "d".repeat(40))
            assertThrows(IOException::class.java) { MinecraftLock.requireManifest(lock(), changed) }
        }
        // A pinned Mojang manifest can refer to an index not in the lock's list
        // of alternate, later-republished indexes; its own SHA-1 is authoritative.
        MinecraftLock.requireManifest(lock(),
            manifest().put("assetIndex", JSONObject().put("sha1", "e".repeat(40))))
        val invalid = manifest().put("assetIndex", JSONObject().put("sha1", "not-a-checksum"))
        assertThrows(IOException::class.java) { MinecraftLock.requireManifest(lock(), invalid) }
    }
}
