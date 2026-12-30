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

    /** The signed bundle pins both jars. The manifest itself pins the current asset
     * index; `accepted_asset_index_sha1` lists *other* index bytes published under
     * the same ID, not the index the current manifest says to download. */
    fun requireManifest(lock: JSONObject, manifest: JSONObject) {
        val downloads = manifest.getJSONObject("downloads")
        for (type in listOf("client", "server")) {
            if (downloads.getJSONObject(type).getString("sha1") != lock.getString("${type}_sha1")) {
                throw IOException("Minecraft version file has an unexpected $type checksum")
            }
        }
        val sha = manifest.getJSONObject("assetIndex").getString("sha1")
        if (!Regex("[a-fA-F0-9]{40}").matches(sha)) {
            throw IOException("Minecraft version file has an invalid asset-index checksum")
        }
    }
}
