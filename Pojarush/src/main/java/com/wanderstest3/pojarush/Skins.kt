package com.wanderstest3.pojarush

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.content.Context
import com.wanderstest3.pojarush.horizon.HorizonManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

data class SkinData(val skin: Bitmap?, val cape: Bitmap?, val slim: Boolean)

object SkinLayout {
    private val limbs = arrayOf(
        intArrayOf(4, 16, 16, 32, 4, 4),
        intArrayOf(8, 16, 16, 32, 4, 4),
        intArrayOf(0, 20, 24, 32, 4, 12),
        intArrayOf(4, 20, 16, 32, 4, 12),
        intArrayOf(8, 20, 8, 32, 4, 12),
        intArrayOf(12, 20, 16, 32, 4, 12),
        intArrayOf(44, 16, -8, 32, 4, 4),
        intArrayOf(48, 16, -8, 32, 4, 4),
        intArrayOf(40, 20, 0, 32, 4, 12),
        intArrayOf(44, 20, -8, 32, 4, 12),
        intArrayOf(48, 20, -16, 32, 4, 12),
        intArrayOf(52, 20, -8, 32, 4, 12),
    )

    fun isLegacy(width: Int, height: Int) = width >= 64 && width % 64 == 0 && height * 2 == width

    fun toModern(pixels: IntArray, width: Int, height: Int): IntArray? {
        if (!isLegacy(width, height) || pixels.size < width * height) return null
        val k = width / 64
        val out = IntArray(width * width)
        System.arraycopy(pixels, 0, out, 0, width * height)
        for (r in limbs) {
            val sx = r[0] * k
            val sy = r[1] * k
            val ox = r[2] * k
            val oy = r[3] * k
            val w = r[4] * k
            val h = r[5] * k
            for (y in 0 until h) for (x in 0 until w) {
                out[(sy + oy + y) * width + sx + ox + w - 1 - x] = out[(sy + y) * width + sx + x]
            }
        }
        fun opaque(x0: Int, y0: Int, x1: Int, y1: Int) {
            for (y in y0 * k until y1 * k) for (x in x0 * k until x1 * k) {
                out[y * width + x] = out[y * width + x] or (0xFF shl 24)
            }
        }
        opaque(0, 0, 32, 16)
        var hatOpaque = true
        for (y in 0 until 32 * k) for (x in 32 * k until 64 * k) {
            if ((out[y * width + x] ushr 24) < 128) hatOpaque = false
        }
        if (hatOpaque) {
            for (y in 0 until 32 * k) for (x in 32 * k until 64 * k) {
                out[y * width + x] = out[y * width + x] and 0x00FFFFFF
            }
        }
        opaque(0, 16, 64, 32)
        opaque(16, 48, 48, 64)
        return out
    }
}

object Skins {
    private val defaultNames = listOf("steve", "alex", "ari", "efe", "kai", "makena", "noor", "sunny", "zuri")
    private const val PACK_NAME = "Pojarush Skin.zip"
    private const val PACK_TIME = 1_704_067_200_000L

    fun localFile(profile: Profile): File =
        File(Paths.publicRoot, "skins/" + profile.key.replace(':', '_') + ".png")

    private fun httpsOf(url: String) = if (url.startsWith("http://")) "https://" + url.removePrefix("http://") else url

    private fun fetchBitmap(url: String): Bitmap? = runCatching {
        Http.client.newCall(Request.Builder().url(httpsOf(url)).build()).execute().use { r ->
            if (!r.isSuccessful) return@use null
            val bytes = r.body.bytes()
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inScaled = false })
        }
    }.getOrNull()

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

    private fun detectSlim(skin: Bitmap): Boolean {
        if (skin.height != skin.width) return false
        val k = skin.width / 64f
        val x = (54 * k).toInt().coerceIn(0, skin.width - 1)
        val y = (20 * k).toInt().coerceIn(0, skin.height - 1)
        return (skin.getPixel(x, y) ushr 24) == 0
    }

    suspend fun load(profile: Profile): SkinData = withContext(Dispatchers.IO) {
        val local = localFile(profile)
        if (local.isFile) {
            val bitmap = runCatching { BitmapFactory.decodeFile(local.absolutePath, BitmapFactory.Options().apply { inScaled = false }) }.getOrNull()
            if (bitmap != null) return@withContext SkinData(bitmap, null, detectSlim(bitmap))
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
                val skinBitmap = skin?.optString("url")?.takeIf { it.isNotBlank() }?.let(::fetchBitmap)
                    ?: fetchBitmap("https://skinsystem.ely.by/skins/" + Uri.encode(profile.name) + ".png")
                val slim = skin?.optJSONObject("metadata")?.optString("model").equals("slim", true)
                SkinData(skinBitmap, cape?.optString("url")?.takeIf { it.isNotBlank() }?.let(::fetchBitmap), slim)
            }
            else -> SkinData(null, null, false)
        }
    }

    fun importLocal(context: Context, profile: Profile, uri: Uri) {
        val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: throw IOException("Empty file")
        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            ?: throw IOException("Not a PNG image")
        val ok = bitmap.width >= 64 && (bitmap.height == bitmap.width || bitmap.height * 2 == bitmap.width)
        if (!ok) throw IOException("A skin is 64x64 or 64x32 pixels (or the same ratio at a higher resolution)")
        val file = localFile(profile)
        file.parentFile?.mkdirs()
        file.writeBytes(bytes)
        buildPack()
    }

    fun modernLayout(bytes: ByteArray): ByteArray {
        val options = BitmapFactory.Options().apply {
            inScaled = false
            inPremultiplied = false
        }
        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options) ?: return bytes
        if (!SkinLayout.isLegacy(bitmap.width, bitmap.height)) return bytes
        val w = bitmap.width
        val pixels = IntArray(w * bitmap.height)
        bitmap.getPixels(pixels, 0, w, 0, 0, w, bitmap.height)
        val modern = SkinLayout.toModern(pixels, w, bitmap.height) ?: return bytes
        val out = Bitmap.createBitmap(w, w, Bitmap.Config.ARGB_8888)
        out.setPixels(modern, 0, w, 0, 0, w, w)
        return java.io.ByteArrayOutputStream().use {
            out.compress(Bitmap.CompressFormat.PNG, 100, it)
            it.toByteArray()
        }
    }

    fun clearLocal(profile: Profile) {
        localFile(profile).delete()
        buildPack()
    }

    fun buildPack(active: Profile? = Accounts.profile.value) {
        val pack = File(HorizonManager.resourcePacksDir, PACK_NAME)
        val source = if (active == null || active.microsoft) null else localFile(active).takeIf { it.isFile }
        if (source == null) {
            pack.delete()
            return
        }
        HorizonManager.resourcePacksDir.mkdirs()
        val bytes = modernLayout(source.readBytes())
        val out = java.io.ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            fun put(name: String, data: ByteArray) {
                zip.putNextEntry(ZipEntry(name).apply { time = PACK_TIME })
                zip.write(data)
                zip.closeEntry()
            }
            put(
                "pack.mcmeta",
                """{"pack":{"pack_format":97,"min_format":97,"max_format":97,"description":"Pojarush offline skin"}}""".toByteArray()
            )
            for (name in defaultNames) {
                put("assets/minecraft/textures/entity/player/wide/$name.png", bytes)
                put("assets/minecraft/textures/entity/player/slim/$name.png", bytes)
            }
        }
        val zipped = out.toByteArray()
        // Built before every start: the file is only replaced when the skin changed.
        if (pack.isFile && runCatching { pack.readBytes().contentEquals(zipped) }.getOrDefault(false)) return
        val temp = File(pack.parentFile, ".$PACK_NAME.part")
        temp.writeBytes(zipped)
        if (!temp.renameTo(pack)) {
            temp.copyTo(pack, overwrite = true)
            temp.delete()
        }
    }
}
