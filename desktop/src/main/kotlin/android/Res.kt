@file:Suppress("PackageDirectoryMismatch", "UNUSED_PARAMETER", "unused")

package android.content.res

import com.wanderstest3.pojarush.desktop.Places
import com.wanderstest3.pojarush.desktop.Texts
import java.io.File
import java.io.FileNotFoundException
import java.io.InputStream
import java.util.Locale

/** What the APK has in `assets`, which comes beside the program on a PC. */
object AssetManager {
    fun open(path: String): InputStream = File(Places.assets, path).takeIf { it.isFile }?.inputStream() ?: throw FileNotFoundException(path)
    fun list(path: String): Array<String>? = File(Places.assets, path).list()
}

object Resources {
    class DisplayMetrics(val widthPixels: Int, val heightPixels: Int, val density: Float)
    class Locales(private val one: Locale) {
        operator fun get(index: Int): Locale = one
    }
    class Configuration(val locales: Locales)

    val displayMetrics: DisplayMetrics get() = java.awt.Toolkit.getDefaultToolkit().screenSize.let { DisplayMetrics(it.width, it.height, 1f) }
    val configuration: Configuration get() = Configuration(Locales(Texts.locale))
    fun getString(id: Int, vararg values: Any?): String = Texts.of(id).let { if (values.isEmpty()) it else String.format(Texts.locale, it, *values) }
}
