package com.wanderstest3.pojarush.javaedition

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import com.wanderstest3.pojarush.Paths
import com.wanderstest3.pojarush.horizon.HorizonManager
import java.io.File
import java.util.zip.ZipFile

/** The block a version is known by, drawn out of the Minecraft the player downloaded: the launcher
 * brings none of the game's pictures. */
object BlockIcons {
    /** A block's faces by their textures' names, `|` between one and what to take in older games. */
    enum class Block(val top: String, val left: String, val right: String = left, val tint: Int = 0) {
        GRASS("grass_block_top|grass_top", "grass_block_side|grass_side", tint = 0x7CBD6B),
        COMMAND("command_block_front|command_block", "command_block_side|command_block"),
        COBBLESTONE("cobblestone", "cobblestone"),
        CRAFTING("crafting_table_top", "crafting_table_front", "crafting_table_side"),
        LOOM("loom_top|crafting_table_top", "loom_front|crafting_table_front", "loom_side|crafting_table_side"),
        CARTOGRAPHY("cartography_table_top|crafting_table_top", "cartography_table_side1|crafting_table_front", "cartography_table_side2|crafting_table_side"),
        FURNACE("furnace_top", "furnace_front|furnace_front_off", "furnace_side"),
        SMITHING("smithing_table_top|furnace_top", "smithing_table_front|furnace_front|furnace_front_off", "smithing_table_side|furnace_side"),
        TNT("tnt_top", "tnt_side"),
        /** These two have an icon of their own: OptiFine's is on its site, and until it is here a lamp takes its place. */
        OPTIFINE("redstone_lamp_on", "redstone_lamp_on"),
        NYX("", ""),
    }

    private const val SIDE = 96
    private val folder: File get() = File(Paths.privateRoot, "java/blocks")

    fun of(version: InstalledVersion): Block = when (version.loader) {
        Loader.VANILLA -> of(version.game)
        else -> of(version.loader)
    }

    fun of(loader: Loader): Block = when (loader) {
        Loader.VANILLA -> Block.GRASS
        Loader.FABRIC -> Block.LOOM
        Loader.QUILT -> Block.CARTOGRAPHY
        Loader.FORGE -> Block.FURNACE
        Loader.NEOFORGE -> Block.SMITHING
        Loader.OPTIFINE -> Block.OPTIFINE
        Loader.NYX -> Block.NYX
    }

    fun of(game: String): Block {
        val known = Mojang.find(game) ?: return if (Regex("\\d+(\\.\\d+)+").matches(game)) Block.GRASS else Block.COMMAND
        return when {
            Mojang.isJoke(known) -> Block.TNT
            known.kind == Mojang.Kind.RELEASE -> Block.GRASS
            known.kind == Mojang.Kind.SNAPSHOT -> Block.COMMAND
            else -> Block.COBBLESTONE
        }
    }

    /** The picture's file, made the first time; null while there is no Minecraft to take it from. */
    fun file(block: Block): File? = (if (block == Block.OPTIFINE) optifine() else null) ?: drawn(block)

    private fun optifine(): File? {
        val file = File(folder, "optifine-icon.png")
        if (!file.isFile) runCatching { Fetcher.one(Fetch(OptiFine.ICON, file), tries = 1) }
        return file.takeIf { it.isFile }
    }

    @Synchronized
    private fun drawn(block: Block): File? {
        val file = File(folder, block.name.lowercase() + ".png")
        if (file.isFile) return file
        for (jar in jars()) {
            val drawn = runCatching { ZipFile(jar).use { draw(it, block) } }.getOrNull() ?: continue
            folder.mkdirs()
            file.outputStream().use { drawn.compress(Bitmap.CompressFormat.PNG, 100, it) }
            return file
        }
        return null
    }

    /** Pictures of the game by their names inside `textures`, from the newest Minecraft that has the first of them. */
    fun textures(names: List<String>): List<Bitmap?> {
        for (jar in jars()) {
            val found = runCatching {
                ZipFile(jar).use { zip ->
                    names.map { name ->
                        val old = name.replace("block/", "blocks/").replace("item/", "items/")
                        val entry = zip.getEntry("assets/minecraft/textures/$name.png") ?: zip.getEntry("assets/minecraft/textures/$old.png")
                        entry?.let { e -> zip.getInputStream(e).use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inScaled = false }) } }
                    }
                }
            }.getOrNull() ?: continue
            if (found.firstOrNull() != null) return found
        }
        return List(names.size) { null }
    }

    /** The Minecrafts there are, the newest first. */
    private fun jars(): List<File> {
        val rust = File(HorizonManager.staging, "versions").listFiles().orEmpty().map { File(it, "${it.name}.jar") }
        val java = JavaFiles.versions.listFiles().orEmpty().map { File(it, "${it.name}.jar") }
        return (rust + java).filter { it.isFile && it.length() > 1_000_000 }.sortedByDescending { it.lastModified() }
    }

    private fun texture(zip: ZipFile, names: String): Bitmap? {
        for (name in names.split('|')) for (place in listOf("block", "blocks")) {
            val entry = zip.getEntry("assets/minecraft/textures/$place/$name.png") ?: continue
            val whole = zip.getInputStream(entry).use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inScaled = false }) } ?: continue
            // An animated texture has its frames below each other.
            return if (whole.height > whole.width) Bitmap.createBitmap(whole, 0, 0, whole.width, whole.width) else whole
        }
        return null
    }

    private fun draw(zip: ZipFile, block: Block): Bitmap? {
        val top = texture(zip, block.top) ?: return null
        val left = texture(zip, block.left) ?: return null
        val right = texture(zip, block.right) ?: return null
        val out = Bitmap.createBitmap(SIDE, SIDE, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val s = SIDE.toFloat()
        val w = s * 0.46f
        val rise = w / 2f
        val tall = s * 0.52f
        val x = s / 2f
        val y = (s - 2 * rise - tall) / 2f
        fun face(picture: Bitmap, light: Float, tint: Int, corners: FloatArray) {
            val p = picture.width.toFloat()
            val matrix = Matrix().apply { setPolyToPoly(floatArrayOf(0f, 0f, p, 0f, p, p, 0f, p), 0, corners, 0, 4) }
            fun of(shift: Int) = light * (if (tint == 0) 1f else ((tint shr shift) and 0xFF) / 255f)
            canvas.drawBitmap(picture, matrix, Paint().apply {
                isFilterBitmap = false
                isAntiAlias = true
                colorFilter = ColorMatrixColorFilter(ColorMatrix().apply { setScale(of(16), of(8), of(0), 1f) })
            })
        }
        face(top, 1f, block.tint, floatArrayOf(x, y, x + w, y + rise, x, y + 2 * rise, x - w, y + rise))
        face(left, 0.80f, 0, floatArrayOf(x - w, y + rise, x, y + 2 * rise, x, y + 2 * rise + tall, x - w, y + rise + tall))
        face(right, 0.60f, 0, floatArrayOf(x, y + 2 * rise, x + w, y + rise, x + w, y + rise + tall, x, y + 2 * rise + tall))
        return out
    }
}
