package com.wanderstest3.pojarush.desktop

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.res.loadXmlImageVector
import androidx.compose.ui.unit.Density
import org.xml.sax.InputSource
import java.io.File
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import javax.xml.parsers.DocumentBuilderFactory

/** The names of the numbers in [com.wanderstest3.pojarush.R]. */
internal object Names {
    private val all: Map<Int, String> by lazy {
        Names::class.java.getResourceAsStream("/res/names.txt")!!.bufferedReader().readLines().associate { it.substringBefore(' ').toInt() to it.substringAfter(' ') }
    }

    fun of(id: Int): String = all[id] ?: error("resource $id")
}

/** The launcher's words, out of the phone's own files of them. */
object Texts {
    var locale: Locale by mutableStateOf(Locale.getDefault())
        private set
    private val read = ConcurrentHashMap<String, Map<String, String>>()

    fun use(tag: String) {
        locale = if (tag.isEmpty()) Locale.getDefault() else Locale.forLanguageTag(tag)
    }

    /** From the closest folder to the farthest, as Android looks. */
    private fun folders(locale: Locale): List<String> {
        val language = if (locale.language == "id") "in" else locale.language
        val country = if (language == "zh" && locale.script == "Hant" || locale.country in setOf("HK", "MO") && language == "zh") "TW" else if (language == "zh" && locale.country.isEmpty()) "CN" else locale.country
        return listOf("values-$language-r$country", "values-$language", "values")
    }

    /** The PC's own words are in front of the phone's. */
    private fun table(folder: String): Map<String, String> = read.getOrPut(folder) { strings(File(Places.res, "$folder/strings.xml")) + strings(File(Places.res, "$folder/pc.xml")) }

    private fun strings(file: File): Map<String, String> {
        if (!file.isFile) return emptyMap()
        val list = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(InputSource(file.inputStream())).getElementsByTagName("string")
        return (0 until list.length).associate { i -> list.item(i).let { it.attributes.getNamedItem("name").nodeValue to plain(it.textContent) } }
    }

    /** Android's own way of writing them: quotes and breaks after a backslash, and spaces as one. */
    internal fun plain(text: String): String {
        val quoted = text.length > 1 && text.startsWith('"') && text.endsWith('"') && !text.endsWith("\\\"")
        val inner = if (quoted) text.substring(1, text.length - 1) else text.trim().replace(Regex("\\s+"), " ")
        val out = StringBuilder()
        var i = 0
        while (i < inner.length) {
            val c = inner[i++]
            if (c != '\\' || i == inner.length) {
                out.append(c)
                continue
            }
            when (val next = inner[i++]) {
                'n' -> out.append('\n')
                't' -> out.append('\t')
                'u' -> {
                    out.append(inner.substring(i, i + 4).toInt(16).toChar())
                    i += 4
                }
                else -> out.append(next)
            }
        }
        return out.toString()
    }

    fun of(id: Int): String {
        val name = Names.of(id).substringAfter('/')
        return folders(locale).firstNotNullOfOrNull { table(it)[name] } ?: name
    }
}

/** The phone's pictures: those drawn with lines, and those with pixels. */
object Drawables {
    fun of(id: Int, density: Density): Any {
        val name = Names.of(id).substringAfter('/')
        val file = Places.res.listFiles { f -> f.name.startsWith("drawable") }.orEmpty().firstNotNullOfOrNull { folder -> folder.listFiles { f -> f.name.substringBefore('.') == name }?.firstOrNull() } ?: error("drawable $name")
        return if (file.extension == "xml") file.inputStream().use { loadXmlImageVector(InputSource(it), density) }
        else org.jetbrains.skia.Image.makeFromEncoded(file.readBytes()).toComposeImageBitmap() as ImageBitmap
    }
}
