package com.wanderstest3.pojarush

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.content.Context
import com.wanderstest3.pojarush.horizon.HorizonManager
import com.wanderstest3.pojarush.javaedition.BlockIcons
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.IOException

data class SkinData(val skin: Bitmap?, val cape: Bitmap?, val slim: Boolean)

object Skins {
    /** What the game draws a name without a skin of its own with: Alex or Steve, by the arms chosen
     * in the launcher. It comes from the prepared game files, or from any Minecraft Java there is. */
    fun defaultSkin(slim: Boolean): Bitmap? {
        val name = if (slim) "slim/alex" else "wide/steve"
        val file = File(HorizonManager.resources, "assets/minecraft/textures/entity/player/$name.png")
        return BitmapFactory.decodeFile(file.absolutePath, BitmapFactory.Options().apply { inScaled = false })
            ?: listOf("player/$name", name.substringAfter('/')).firstNotNullOfOrNull { BlockIcons.textures(listOf("entity/$it")).first() }
    }

    /** Kept in Android/data, which the gallery does not scan; older versions kept skins in the public folder. */
    fun localFile(profile: Profile): File {
        val dir = File(Paths.appData, "skins")
        Media.moveOld("skins", dir)
        return File(dir, profile.key.replace(':', '_') + ".png")
    }

    /** The cape picked for an offline account, beside its skin. */
    fun capeFile(profile: Profile): File = localFile(profile).let { File(it.parentFile, it.nameWithoutExtension + ".cape.png") }

    /** The skin and the cape an Ely.by account has on the service, kept for the game, which can't ask for them. */
    private fun elyFile(profile: Profile): File = localFile(profile).let { File(it.parentFile, it.nameWithoutExtension + ".ely.png") }
    private fun elyCape(profile: Profile): File = localFile(profile).let { File(it.parentFile, it.nameWithoutExtension + ".ely.cape.png") }

    /** What the game draws the player with: the skin picked in the launcher, or the account's own. */
    fun gameFile(profile: Profile): File =
        localFile(profile).let { if (!it.isFile && profile.ely && elyFile(profile).isFile) elyFile(profile) else it }

    fun gameCape(profile: Profile): File? =
        capeFile(profile).takeIf { it.isFile } ?: elyCape(profile).takeIf { profile.ely && it.isFile }

    private fun keep(file: File, bytes: ByteArray?) {
        runCatching {
            if (bytes == null) file.delete() else if (!file.isFile || !file.readBytes().contentEquals(bytes)) replace(file, bytes)
        }
    }

    private fun localCape(profile: Profile): Bitmap? = capeFile(profile).takeIf { it.isFile }?.let {
        runCatching { BitmapFactory.decodeFile(it.absolutePath, BitmapFactory.Options().apply { inScaled = false }) }.getOrNull()
    }

    /** The cape in a picture of any kind the phone reads, as the game's PNG. */
    fun capeOf(context: Context, bytes: ByteArray): ByteArray {
        val bitmap = decode(bytes) ?: throw IOException(context.getString(com.wanderstest3.pojarush.R.string.cape_size))
        if (bitmap.width < 64 || bitmap.width != bitmap.height * 2) throw IOException(context.getString(com.wanderstest3.pojarush.R.string.cape_size))
        return if (isPng(bytes)) bytes else png(bitmap)
    }

    fun wearCape(profile: Profile, png: ByteArray) = replace(capeFile(profile), png)
    fun wear(profile: Profile, png: ByteArray) = replace(localFile(profile), png)

    fun clearCape(profile: Profile) {
        capeFile(profile).delete()
    }

    /** Writes a file whole: a running game never reads half of it. */
    private fun replace(file: File, bytes: ByteArray) {
        file.parentFile?.mkdirs()
        val temp = File(file.parentFile, ".${file.name}.part")
        temp.writeBytes(bytes)
        if (!temp.renameTo(file)) {
            temp.copyTo(file, overwrite = true)
            temp.delete()
        }
    }

    /** The arms the game draws the skin with, next to it, so a running game takes a change. */
    fun writeModel(profile: Profile, model: String) {
        val file = localFile(profile)
        runCatching { File(file.path + ".model").writeText(model) }
    }

    private fun httpsOf(url: String) = if (url.startsWith("http://")) "https://" + url.removePrefix("http://") else url

    private fun fetchBytes(url: String): ByteArray? = runCatching {
        Http.client.newCall(Request.Builder().url(httpsOf(url)).build()).execute().use { r -> if (r.isSuccessful) r.body.bytes() else null }
    }.getOrNull()

    private fun decode(bytes: ByteArray): Bitmap? = runCatching {
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inScaled = false })
    }.getOrNull()

    private fun fetchBitmap(url: String): Bitmap? = fetchBytes(url)?.let(::decode)

    private fun fetchJson(url: String, token: String? = null): JSONObject? = runCatching {
        val builder = Request.Builder().url(url)
        if (token != null) builder.header("Authorization", "Bearer $token")
        Http.client.newCall(builder.build()).execute().use { r ->
            if (!r.isSuccessful) return@use null
            JSONObject(r.body.string())
        }
    }.getOrNull()

    private fun sessionTextures(uuid: String): JSONObject? = runCatching {
        val id = uuid.replace("-", "").takeIf { it.length == 32 } ?: return@runCatching null
        val profile = fetchJson("https://sessionserver.mojang.com/session/minecraft/profile/$id") ?: return@runCatching null
        val props = profile.optJSONArray("properties") ?: return@runCatching null
        for (i in 0 until props.length()) {
            val p = props.getJSONObject(i)
            if (p.optString("name") == "textures") {
                val decoded = String(android.util.Base64.decode(p.optString("value"), android.util.Base64.DEFAULT))
                return@runCatching JSONObject(decoded).optJSONObject("textures")
            }
        }
        null
    }.getOrNull()

    /** Whether [skin] was painted for arms of three pixels, as Alex's. */
    fun isSlim(skin: Bitmap): Boolean {
        if (skin.height != skin.width) return false
        val k = skin.width / 64f
        val x = (54 * k).toInt().coerceIn(0, skin.width - 1)
        val y = (20 * k).toInt().coerceIn(0, skin.height - 1)
        return (skin.getPixel(x, y) ushr 24) == 0
    }

    /** The skin and cape of [profile]. An offline name without a skin of its own has none, or with
     * [defaultArms] ("slim" or "wide") the one the game gives it. */
    suspend fun load(profile: Profile, defaultArms: String? = null): SkinData = withContext(Dispatchers.IO) {
        val local = localFile(profile)
        if (local.isFile) {
            val bitmap = runCatching { BitmapFactory.decodeFile(local.absolutePath, BitmapFactory.Options().apply { inScaled = false }) }.getOrNull()
            if (bitmap != null) return@withContext SkinData(bitmap, localCape(profile), isSlim(bitmap))
        }
        when {
            profile.microsoft -> {
                val json = fetchJson("https://api.minecraftservices.com/minecraft/profile", profile.accessToken.takeIf { it.isNotBlank() })
                val skins = json?.optJSONArray("skins")
                val capes = json?.optJSONArray("capes")
                var skinUrl: String? = null
                var slim = false
                if (skins != null) for (i in 0 until skins.length()) {
                    val o = skins.getJSONObject(i)
                    if (o.optString("state") == "ACTIVE") {
                        skinUrl = o.optString("url")
                        slim = o.optString("variant").equals("SLIM", true)
                    }
                }
                var capeUrl: String? = null
                if (capes != null) for (i in 0 until capes.length()) {
                    val o = capes.getJSONObject(i)
                    if (o.optString("state") == "ACTIVE") capeUrl = o.optString("url")
                }
                if (skinUrl == null) {
                    // The public profile needs no token: a token not refreshed yet, or refused, still shows the skin.
                    val textures = sessionTextures(profile.uuid)
                    skinUrl = textures?.optJSONObject("SKIN")?.optString("url")?.takeIf { it.isNotBlank() }
                    slim = textures?.optJSONObject("SKIN")?.optJSONObject("metadata")?.optString("model").equals("slim", true)
                    if (capeUrl == null) capeUrl = textures?.optJSONObject("CAPE")?.optString("url")?.takeIf { it.isNotBlank() }
                }
                SkinData(skinUrl?.let(::fetchBitmap), capeUrl?.let(::fetchBitmap), slim)
            }
            profile.ely -> {
                val json = fetchJson("https://skinsystem.ely.by/textures/" + Uri.encode(profile.name))
                val skin = json?.optJSONObject("SKIN")
                val cape = json?.optJSONObject("CAPE")
                val skinBytes = (skin?.optString("url")?.takeIf { it.isNotBlank() }?.let(::fetchBytes)
                    ?: fetchBytes("https://skinsystem.ely.by/skins/" + Uri.encode(profile.name) + ".png"))?.takeIf { decode(it) != null }
                val capeBytes = cape?.optString("url")?.takeIf { it.isNotBlank() }?.let(::fetchBytes)?.takeIf { decode(it) != null }
                val slim = skin?.optJSONObject("metadata")?.optString("model").equals("slim", true)
                // Without an answer (no connection) what was kept stays.
                if (json != null || skinBytes != null) {
                    keep(elyFile(profile), skinBytes?.let(::forGame))
                    keep(File(elyFile(profile).path + ".model"), (if (slim) "slim" else "wide").toByteArray())
                    keep(elyCape(profile), capeBytes)
                }
                val shown = skinBytes?.let(::decode) ?: elyFile(profile).takeIf { it.isFile }?.let { decode(it.readBytes()) }
                SkinData(shown, localCape(profile) ?: capeBytes?.let(::decode), slim)
            }
            else -> SkinData(defaultArms?.let { defaultSkin(it == "slim") }, localCape(profile), defaultArms == "slim")
        }
    }

    fun importLocal(context: Context, profile: Profile, uri: Uri) {
        val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: throw IOException("Empty file")
        replace(localFile(profile), skinOf(context, bytes))
    }

    /** The skin in a picture of any kind the phone reads, as the game's PNG. */
    fun skinOf(context: Context, bytes: ByteArray): ByteArray {
        val bitmap = decode(bytes) ?: throw IOException(context.getString(com.wanderstest3.pojarush.R.string.donor_skin_invalid))
        val ok = bitmap.width >= 64 && (bitmap.height == bitmap.width || bitmap.height * 2 == bitmap.width)
        if (!ok) throw IOException(context.getString(com.wanderstest3.pojarush.R.string.donor_skin_invalid))
        return forGame(bytes) ?: throw IOException(context.getString(com.wanderstest3.pojarush.R.string.donor_skin_invalid))
    }

    private val PNG = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)

    private fun isPng(bytes: ByteArray) = bytes.size > PNG.size && PNG.indices.all { bytes[it] == PNG[it] }

    fun png(bitmap: Bitmap): ByteArray = java.io.ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()

    /** Where a skin's second layer is: the hat, the jacket, the sleeves and the trousers. */
    private fun second(x: Int, y: Int) = if (y < 16) x >= 32 else if (y in 32..47) x < 56 else y >= 48 && (x < 16 || x >= 48)
    /** What no part of a skin uses. */
    private fun unused(x: Int, y: Int) = y < 8 && (x < 8 || x in 24..39 || x >= 56) || y in 16..19 && (x < 4 || x in 12..19 || x in 36..43 || x >= 52) || y in 20..31 && x >= 56

    /** A JPEG has nothing see-through: what its unused places were painted with would cover the player from the second
     * layer. That color, or what the compression made of it, goes from there. */
    internal fun clear(pixels: IntArray, width: Int) {
        val empty = pixels.indices.filter { unused(it % width, it / width) }.map { pixels[it] }
        fun middle(shift: Int) = empty.map { (it shr shift) and 0xFF }.sorted()[empty.size / 2]
        val back = intArrayOf(middle(16), middle(8), middle(0))
        fun far(color: Int) = maxOf(kotlin.math.abs(((color shr 16) and 0xFF) - back[0]), kotlin.math.abs(((color shr 8) and 0xFF) - back[1]), kotlin.math.abs((color and 0xFF) - back[2]))
        for (i in pixels.indices) {
            val x = i % width
            val y = i / width
            if ((unused(x, y) || second(x, y)) && far(pixels[i]) < 44) pixels[i] = 0
        }
    }

    /** The skin as the game reads it, a PNG 64 pixels wide: any other picture or size left the
     * player with the default skin. */
    private fun forGame(bytes: ByteArray): ByteArray? {
        val options = BitmapFactory.Options().apply {
            inScaled = false
            inPremultiplied = false
        }
        val skin = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options) ?: return null
        if (isPng(bytes) && skin.width == 64) return bytes
        val width = 64
        val height = if (skin.height == skin.width) 64 else 32
        val pixels = IntArray(width * height) { i ->
            val x = (i % width * 2 + 1) * skin.width / (width * 2)
            val y = (i / width * 2 + 1) * skin.height / (height * 2)
            skin.getPixel(x, y)
        }
        if (!skin.hasAlpha()) clear(pixels, width)
        val small = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        small.isPremultiplied = false
        small.setPixels(pixels, 0, width, 0, 0, width, height)
        return java.io.ByteArrayOutputStream().also { small.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
    }

    /** Puts right a skin an older version kept as it came. */
    fun prepareForGame(profile: Profile) {
        runCatching {
            val file = localFile(profile)
            if (!file.isFile) return
            val bytes = file.readBytes()
            val ready = forGame(bytes) ?: return
            if (ready !== bytes) replace(file, ready)
        }
    }

    fun clearLocal(profile: Profile) {
        localFile(profile).delete()
    }
}
