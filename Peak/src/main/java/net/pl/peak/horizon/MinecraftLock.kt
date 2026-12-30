package net.pl.peak.horizon

import java.io.IOException
import org.json.JSONObject

/** Do not send a 26.3 request using checksums from a newer game's preparation bundle.
 * The APK's native engine, packaged research lock and downloader must be one version. */
internal object MinecraftLock {
    fun requireVersion(lock: JSONObject, version: String) {
        val bundled = lock.optString("version")
        if (bundled != version) throw IOException(
            "This Peak APK bundles Minecraft $bundled but its launcher needs $version. " +
                "Install the matching Peak APK without clearing your app data."
        )
    }

    /** The signed bundle pins both jars and all accepted asset indexes. Don't accept a
     * different Mojang version file simply because it has a valid SHA-1 of its own. */
    fun requireManifest(lock: JSONObject, manifest: JSONObject) {
        val downloads = manifest.getJSONObject("downloads")
        for (type in listOf("client", "server")) {
            if (downloads.getJSONObject(type).getString("sha1") != lock.getString("${type}_sha1")) {
                throw IOException("Minecraft version file has an unexpected $type checksum")
            }
        }
        val indexes = lock.getJSONArray("accepted_asset_index_sha1")
        val sha = manifest.getJSONObject("assetIndex").getString("sha1")
        if ((0 until indexes.length()).none { indexes.getString(it) == sha }) {
            throw IOException("Minecraft version file has an unexpected asset-index checksum")
        }
    }
}
