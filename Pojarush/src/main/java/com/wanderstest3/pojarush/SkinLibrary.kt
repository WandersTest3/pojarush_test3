package com.wanderstest3.pojarush

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.File
import java.nio.ByteBuffer
import java.security.MessageDigest

/** Every skin and every cape the player put in the launcher, to go back to one without looking for its file again. */
object SkinLibrary {
    /** One of them: its file's name is of what the picture shows, so that the same one is never there twice. */
    class Look(val file: File, val picture: Bitmap, val slim: Boolean)

    private fun folder(capes: Boolean) = File(Paths.appData, if (capes) "skins/capes" else "skins/library")

    private fun decode(bytes: ByteArray): Bitmap? = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inScaled = false })

    /** What tells [picture] from another: its pixels, whatever is under the see-through ones. */
    fun nameOf(picture: Bitmap): String {
        val pixels = IntArray(picture.width * picture.height).also { picture.getPixels(it, 0, picture.width, 0, 0, picture.width, picture.height) }
        val bytes = ByteBuffer.allocate(pixels.size * 4)
        pixels.forEach { bytes.putInt(if (it ushr 24 == 0) 0 else it) }
        return MessageDigest.getInstance("SHA-256").digest(bytes.array()).take(12).joinToString("") { "%02x".format(it) }
    }

    /** Keeps a skin or a cape, which [png] is already the game's own picture of. */
    fun add(png: ByteArray, cape: Boolean): Look? {
        val picture = decode(png) ?: return null
        val file = File(folder(cape).apply { mkdirs() }, nameOf(picture) + ".png")
        if (!file.isFile) file.writeBytes(png)
        file.setLastModified(System.currentTimeMillis())
        return Look(file, picture, !cape && Skins.isSlim(picture))
    }

    /** All of them, the last ones put here or chosen first. What [profile] has on is one of them. */
    fun all(profile: Profile, cape: Boolean): List<Look> {
        val worn = if (cape) Skins.capeFile(profile) else Skins.localFile(profile)
        if (worn.isFile) runCatching {
            val bytes = worn.readBytes()
            decode(bytes)?.let { if (!File(folder(cape), nameOf(it) + ".png").isFile) add(bytes, cape) }
        }
        return folder(cape).listFiles { f -> f.name.endsWith(".png") }.orEmpty().sortedByDescending { it.lastModified() }.mapNotNull { file ->
            runCatching { decode(file.readBytes())?.let { Look(file, it, !cape && Skins.isSlim(it)) } }.getOrNull()
        }
    }

    /** Puts [look] on [profile]: in the launcher, or on the Microsoft account it is of. */
    fun wear(context: Context, profile: Profile, look: Look) {
        look.file.setLastModified(System.currentTimeMillis())
        if (profile.microsoft) {
            MojangLook.skin(profile, look.file.readBytes(), look.slim)
            Skins.clearLocal(profile)
        } else {
            val settings = com.wanderstest3.pojarush.controls.ControlSettings(context)
            val model = if (look.slim) "slim" else "wide"
            settings.skinModel = model
            Skins.writeModel(profile, model)
            Skins.wear(profile, look.file.readBytes())
        }
    }
}
